package com.example.dpi

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader

enum class ShizukuStatus {
    NOT_INSTALLED,
    INSTALLED_NEEDS_BINDING,
    AUTHORIZED_READY
}

data class DpiCommandResult(
    val executed: Boolean,
    val verified: Boolean,
    val command: String,
    val adbFallbackCommand: String,
    val status: ShizukuStatus,
    val beforeDpi: Int,
    val afterDpi: Int,
    val message: String,
    val rawOutput: String = ""
)

object ShizukuDpiEngine {
    const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    const val SAFE_MIN_DPI = 200
    const val SAFE_MAX_DPI = 720

    fun checkStatus(context: Context): ShizukuStatus {
        val installed = isShizukuInstalled(context)
        if (!installed) return ShizukuStatus.NOT_INSTALLED

        // Check via reflection if Shizuku Binder API is active inside this process (no hard crash if absent)
        return runCatching {
            val shizukuCls = Class.forName("rikka.shizuku.Shizuku")
            val pingBinder = shizukuCls.getMethod("pingBinder").invoke(null) as? Boolean ?: false
            if (!pingBinder) return@runCatching ShizukuStatus.INSTALLED_NEEDS_BINDING
            val perm = shizukuCls.getMethod("checkSelfPermission").invoke(null) as? Int ?: -1
            if (perm == PackageManager.PERMISSION_GRANTED) {
                ShizukuStatus.AUTHORIZED_READY
            } else {
                ShizukuStatus.INSTALLED_NEEDS_BINDING
            }
        }.getOrElse {
            ShizukuStatus.INSTALLED_NEEDS_BINDING
        }
    }

    fun isShizukuInstalled(context: Context): Boolean {
        return runCatching {
            context.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
            true
        }.getOrDefault(false)
    }

    fun openShizukuApp(context: Context): Boolean {
        return runCatching {
            val intent = context.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE) ?: return false
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    fun buildDensityCommand(densityDpi: Int): String = "wm density ${densityDpi.coerceIn(SAFE_MIN_DPI, SAFE_MAX_DPI)}"
    fun buildDensityResetCommand(): String = "wm density reset"
    fun buildSizeCommand(widthPx: Int, heightPx: Int): String = "wm size ${widthPx}x${heightPx}"
    fun buildSizeResetCommand(): String = "wm size reset"

    suspend fun applyDensity(
        context: Context,
        targetDpi: Int,
        applyResolution: Boolean = false,
        widthPx: Int = 0,
        heightPx: Int = 0
    ): DpiCommandResult = withContext(Dispatchers.IO) {
        val clamped = targetDpi.coerceIn(SAFE_MIN_DPI, SAFE_MAX_DPI)
        val before = DisplayMetricsReader.readCurrent(context)
        val commands = mutableListOf(buildDensityCommand(clamped))
        if (applyResolution && widthPx > 320 && heightPx > 480) {
            commands.add(buildSizeCommand(widthPx, heightPx))
        }
        val combined = commands.joinToString(" && ")
        val adbCmd = commands.joinToString(" && ") { "adb shell $it" }

        executeAndVerify(context, combined, adbCmd, before.densityDpi, expectedDpi = clamped)
    }

    suspend fun restoreDefault(
        context: Context,
        originalDpi: Int,
        restoreResolution: Boolean
    ): DpiCommandResult = withContext(Dispatchers.IO) {
        val before = DisplayMetricsReader.readCurrent(context)
        val commands = mutableListOf(buildDensityResetCommand())
        if (restoreResolution) commands.add(buildSizeResetCommand())
        val combined = commands.joinToString(" && ")
        val adbCmd = commands.joinToString(" && ") { "adb shell $it" }
        executeAndVerify(context, combined, adbCmd, before.densityDpi, expectedDpi = originalDpi)
    }

    private fun executeAndVerify(
        context: Context,
        shellCommand: String,
        adbFallback: String,
        beforeDpi: Int,
        expectedDpi: Int
    ): DpiCommandResult {
        val status = checkStatus(context)

        if (status == ShizukuStatus.AUTHORIZED_READY) {
            val execAttempt = runViaShizukuReflection(shellCommand)
            val after = DisplayMetricsReader.readCurrent(context)
            val verified = after.densityDpi == expectedDpi || kotlin.math.abs(after.densityDpi - expectedDpi) <= 2
            return DpiCommandResult(
                executed = execAttempt.first,
                verified = verified,
                command = shellCommand,
                adbFallbackCommand = adbFallback,
                status = status,
                beforeDpi = beforeDpi,
                afterDpi = after.densityDpi,
                message = when {
                    verified -> "Verified: display density is now ${after.densityDpi} DPI."
                    execAttempt.first -> "Command ran, but system reported ${after.densityDpi} DPI (expected $expectedDpi DPI). Some OEM ROMs apply changes asynchronously."
                    else -> "Shizuku returned an error: ${execAttempt.second}. Use ADB fallback below."
                },
                rawOutput = execAttempt.second
            )
        }

        // Honest non-root reporting: never claim wm density changed without authorization
        val after = DisplayMetricsReader.readCurrent(context)
        val reason = if (status == ShizukuStatus.NOT_INSTALLED) {
            "Shizuku is not installed on this device. System-wide wm density requires Shizuku (no-root) or ADB shell."
        } else {
            "Shizuku is installed but not running/authorized for Sonic DPI yet. Start Shizuku via Wireless Debugging and grant access, or run the ADB command manually."
        }

        return DpiCommandResult(
            executed = false,
            verified = false,
            command = shellCommand,
            adbFallbackCommand = adbFallback,
            status = status,
            beforeDpi = beforeDpi,
            afterDpi = after.densityDpi,
            message = reason
        )
    }

    private fun runViaShizukuReflection(command: String): Pair<Boolean, String> {
        return runCatching {
            val shizukuCls = Class.forName("rikka.shizuku.Shizuku")
            val newProcess = shizukuCls.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java
            )
            newProcess.isAccessible = true
            val process = newProcess.invoke(null, arrayOf("sh", "-c", command), null, null) as? Process
                ?: return@runCatching false to "Shizuku.newProcess returned null"
            val out = BufferedReader(InputStreamReader(process.inputStream)).readText()
            val err = BufferedReader(InputStreamReader(process.errorStream)).readText()
            val code = process.waitFor()
            val combined = buildString {
                if (out.isNotBlank()) append(out.trim())
                if (err.isNotBlank()) {
                    if (isNotEmpty()) append("\n")
                    append(err.trim())
                }
            }
            (code == 0) to combined.ifBlank { "Exit code: $code" }
        }.getOrElse { ex ->
            false to (ex.message ?: "Shizuku invocation unavailable")
        }
    }
}

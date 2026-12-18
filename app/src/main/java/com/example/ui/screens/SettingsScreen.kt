package com.example.ui.screens

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.dpi.ShizukuDpiEngine
import com.example.dpi.ShizukuStatus
import com.example.gaming.GameAutomationHelper
import com.example.overlay.FloatingEdgeService
import com.example.reader.FileFormatEngine
import com.example.shortcuts.DpiNotificationManager
import com.example.ui.MainViewModel
import com.example.ui.components.GlassCard
import com.example.ui.components.InfoBanner
import com.example.ui.components.SectionHeader
import com.example.ui.components.SonicActionButton
import com.example.ui.components.StatusPill
import com.example.ui.theme.SonicAmber
import com.example.ui.theme.SonicEmerald
import com.example.ui.theme.TextSecondary
import com.example.update.ApkUpdateManager
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(viewModel: MainViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val shizuku by viewModel.shizukuStatus.collectAsStateWithLifecycle()
    val storage by viewModel.storageBreakdown.collectAsStateWithLifecycle()

    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        viewModel.notifyMessage(if (granted) "Notification permission granted" else "Notification permission denied")
    }

    val exportBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            scope.launch {
                val json = viewModel.repo.exportFullBackupJson()
                context.contentResolver.openOutputStream(uri)?.use { it.write(json.toByteArray()) }
                viewModel.notifyMessage("Full backup exported")
            }
        }
    }

    val importBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                val raw = context.contentResolver.openInputStream(uri)?.bufferedReader()?.readText().orEmpty()
                viewModel.repo.importFullBackupJson(raw)
                    .onSuccess { viewModel.notifyMessage("Restored $it profile(s) from backup") }
                    .onFailure { viewModel.notifyMessage("Restore failed: ${it.message}") }
            }
        }
    }

    val hasUsage = GameAutomationHelper.hasUsageAccess(context)
    val hasOverlay = FloatingEdgeService.canDrawOverlays(context)
    val hasNotif = DpiNotificationManager.hasNotificationPermission(context)
    val hasInstall = ApkUpdateManager.canRequestPackageInstalls(context)

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { SectionHeader("Permission Centre", "Only permissions required by enabled features") }

        item {
            PermissionRow(
                title = "Shizuku Authorization",
                description = "Primary no-root engine for wm density / wm size commands.",
                granted = shizuku == ShizukuStatus.AUTHORIZED_READY,
                badge = shizuku.name.replace('_', ' '),
                onAction = {
                    val opened = ShizukuDpiEngine.openShizukuApp(context)
                    if (!opened) viewModel.notifyMessage("Install Shizuku via official Play Store / GitHub, then enable Wireless Debugging.")
                    viewModel.refreshSystemState()
                }
            )
        }
        item {
            PermissionRow(
                title = "Usage Access",
                description = "Optional low-overhead game-exit detection via UsageStatsManager.",
                granted = hasUsage,
                onAction = { GameAutomationHelper.openUsageAccessSettings(context) }
            )
        }
        item {
            PermissionRow(
                title = "Display Over Other Apps",
                description = "Required ONLY if you enable the optional Floating Edge Controller (default OFF).",
                granted = hasOverlay,
                onAction = {
                    runCatching {
                        context.startActivity(
                            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }
                }
            )
        }
        item {
            PermissionRow(
                title = "Notifications (Android 13+)",
                description = "Optional notification bar Gaming / Normal / Reset controls.",
                granted = hasNotif,
                onAction = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
            )
        }
        item {
            PermissionRow(
                title = "Install Unknown Apps",
                description = "Used only when confirming a signature-verified APK in Update Studio.",
                granted = hasInstall,
                onAction = { ApkUpdateManager.openInstallUnknownAppsSettings(context) }
            )
        }

        // Reboot Recovery Toggle
        item {
            GlassCard {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Rounded.RestartAlt, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Column {
                            Text("Reboot Recovery Check", style = MaterialTheme.typography.titleMedium)
                            Text("Restores normal DPI after reboot if Gaming Mode stayed active", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                        }
                    }
                    Switch(
                        checked = settings.rebootRecoveryEnabled,
                        onCheckedChange = { v -> viewModel.updateSettings { it.copy(rebootRecoveryEnabled = v) } }
                    )
                }
            }
        }

        // Transparency Card: Permissions NOT Requested
        item {
            InfoBanner(
                text = "Not Requested: Root (su), Device Admin, INTERNET, QUERY_ALL_PACKAGES, MANAGE_EXTERNAL_STORAGE, or Accessibility Services. Files use Storage Access Framework (SAF) only.",
                icon = Icons.Rounded.Security,
                accent = SonicEmerald
            )
        }

        // Data Backup & Cache Storage
        item { SectionHeader("Data Management & Storage", "Local-first Room DB • cache clean never deletes workspace") }
        item {
            GlassCard {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Storage, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text("Total App Files: ${FileFormatEngine.formatBytes(storage.totalBytes)}", style = MaterialTheme.typography.titleMedium)
                }
                Spacer(Modifier.height(6.dp))
                Text("Workspace: ${FileFormatEngine.formatBytes(storage.workspaceBytes)}", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                Text("Backups: ${FileFormatEngine.formatBytes(storage.backupsBytes)}", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                Text("Extensions: ${FileFormatEngine.formatBytes(storage.extensionsBytes)}", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                Text("Update APKs: ${FileFormatEngine.formatBytes(storage.updatesBytes)}", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                Text("Temporary Cache: ${FileFormatEngine.formatBytes(storage.cacheBytes)}", style = MaterialTheme.typography.bodySmall, color = SonicAmber)
                Spacer(Modifier.height(10.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SonicActionButton(
                        text = "Export Backup",
                        icon = Icons.Rounded.Upload,
                        onClick = { exportBackup.launch("sonic_dpi_full_backup.json") },
                        modifier = Modifier.weight(1f)
                    )
                    SonicActionButton(
                        text = "Restore",
                        icon = Icons.Rounded.Download,
                        onClick = { importBackup.launch(arrayOf("application/json", "*/*")) },
                        outlined = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.height(8.dp))
                SonicActionButton(
                    text = "Clear Cache Only",
                    icon = Icons.Rounded.CleaningServices,
                    onClick = { viewModel.clearCacheSafe() },
                    color = SonicAmber,
                    outlined = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        // Honest Known Limitations
        item {
            GlassCard(borderColor = SonicAmber.copy(alpha = 0.35f)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Info, contentDescription = null, tint = SonicAmber)
                    Text("Honest Architecture & Limitations", style = MaterialTheme.typography.titleMedium)
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "• No root: wm density/size require Shizuku authorization or manual ADB shell.\n" +
                        "• System-wide DPI: Android does not offer true isolated per-app density via shell commands.\n" +
                        "• 7Z archives & legacy binary DOC/XLS/PPT rely on best-effort string extraction or external tools.\n" +
                        "• Full Gradle APK compilation is run on PC/CI, not inside a 4 GB RAM phone.\n" +
                        "• Offline AI runs deterministic parsers immediately; quantized GGUF neural chat requires a native llama.cpp runtime.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
            }
        }
    }
}

@Composable
private fun PermissionRow(
    title: String,
    description: String,
    granted: Boolean,
    badge: String = if (granted) "GRANTED" else "OFF / NEEDED",
    onAction: () -> Unit
) {
    GlassCard(padding = PaddingValues(12.dp), onClick = onAction) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(description, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            }
            StatusPill(badge, if (granted) SonicEmerald else SonicAmber)
        }
    }
}

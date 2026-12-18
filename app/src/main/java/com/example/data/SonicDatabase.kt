package com.example.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        DpiProfileEntity::class,
        DisplayBackupEntity::class,
        AppSettingsEntity::class,
        FileRecordEntity::class,
        ReaderExtensionEntity::class,
        ProjectEditHistoryEntity::class,
        BuildHistoryEntity::class,
        UiThemeConfigEntity::class,
        AiModelConfigEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class SonicDatabase : RoomDatabase() {
    abstract fun sonicDao(): SonicDao

    companion object {
        @Volatile
        private var INSTANCE: SonicDatabase? = null

        fun getInstance(context: Context): SonicDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    SonicDatabase::class.java,
                    "sonic_dpi_manager.db"
                )
                    .fallbackToDestructiveMigration(false)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}

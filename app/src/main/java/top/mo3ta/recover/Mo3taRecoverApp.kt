package top.mo3ta.recover

import android.app.Application
import androidx.room.Room
import top.mo3ta.recover.data.db.Mo3taRecoverDatabase
import top.mo3ta.recover.data.recovery.RecoveryEngine
import top.mo3ta.recover.data.scan.FileScanner
import top.mo3ta.recover.data.settings.SettingsStore

/** Manual dependency container (no DI framework in the MVP). */
class Mo3taRecoverApp : Application() {

    val database: Mo3taRecoverDatabase by lazy {
        Room.databaseBuilder(applicationContext, Mo3taRecoverDatabase::class.java, "mo3ta_recover.db")
            .addMigrations(top.mo3ta.recover.data.db.MIGRATION_1_2)
            .fallbackToDestructiveMigration(dropAllTables = true)
            .build()
    }

    val settings: SettingsStore by lazy { SettingsStore(applicationContext) }

    val fileScanner: FileScanner by lazy { FileScanner(applicationContext, database.scannedFileDao()) }

    val recoveryEngine: RecoveryEngine by lazy { RecoveryEngine(applicationContext) }
}

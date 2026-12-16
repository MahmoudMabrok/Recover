package top.mo3ta.recover

import android.app.Application
import android.content.ComponentCallbacks2
import android.os.Build
import androidx.room.Room
import androidx.room.RoomDatabase
import coil.Coil
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import top.mo3ta.recover.data.db.MIGRATION_1_2
import top.mo3ta.recover.data.db.MIGRATION_2_3
import top.mo3ta.recover.data.db.Mo3taRecoverDatabase
import top.mo3ta.recover.data.perf.PerformanceProfile
import top.mo3ta.recover.data.recovery.RecoveryEngine
import top.mo3ta.recover.data.scan.FileScanner
import top.mo3ta.recover.data.settings.SettingsStore
import java.io.File

/**
 * Manual dependency container + memory-aware Coil [ImageLoaderFactory].
 * Adapts database journaling, thumbnail caches, and I/O buffer sizes for low-end devices.
 */
class Mo3taRecoverApp : Application(), ImageLoaderFactory {

    val performanceProfile: PerformanceProfile by lazy {
        PerformanceProfile.detect(applicationContext)
    }

    val database: Mo3taRecoverDatabase by lazy {
        Room.databaseBuilder(applicationContext, Mo3taRecoverDatabase::class.java, "mo3ta_recover.db")
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
            .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
            .fallbackToDestructiveMigration(dropAllTables = true)
            .build()
    }

    val settings: SettingsStore by lazy { SettingsStore(applicationContext) }

    val fileScanner: FileScanner by lazy {
        FileScanner(applicationContext, database.scannedFileDao(), performanceProfile)
    }

    val recoveryEngine: RecoveryEngine by lazy {
        RecoveryEngine(applicationContext, performanceProfile)
    }

    override fun newImageLoader(): ImageLoader {
        val profile = performanceProfile
        return ImageLoader.Builder(applicationContext)
            .memoryCache {
                MemoryCache.Builder(applicationContext)
                    .maxSizePercent(profile.coilMemoryCachePercent)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(File(cacheDir, "coil_image_cache"))
                    .maxSizeBytes(profile.coilDiskCacheBytes)
                    .build()
            }
            // RGB_565 cuts thumbnail bitmap memory in half on low-RAM devices.
            .allowRgb565(profile.useRgb565Thumbnails)
            .allowHardware(Build.VERSION.SDK_INT >= 28)
            .crossfade(!profile.isLowEnd)
            .respectCacheHeaders(false)
            .build()
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
        ) {
            Coil.imageLoader(applicationContext).memoryCache?.clear()
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        Coil.imageLoader(applicationContext).memoryCache?.clear()
    }
}

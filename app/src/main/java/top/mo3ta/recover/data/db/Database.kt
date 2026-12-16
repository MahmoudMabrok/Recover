package top.mo3ta.recover.data.db

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow
import top.mo3ta.recover.data.model.FileKind
import top.mo3ta.recover.data.model.FileSource
import top.mo3ta.recover.data.model.FileStatus
import top.mo3ta.recover.data.model.IntegrityStatus
import top.mo3ta.recover.data.model.RecoveryRecord
import top.mo3ta.recover.data.model.ScannedFile

@Entity(
    tableName = "scanned_files",
    indices = [
        Index(value = ["dateModifiedSec"]),
        Index(value = ["status"]),
        Index(value = ["lastScanRun"]),
    ],
)
data class ScannedFileEntity(
    @PrimaryKey val dedupKey: String,
    val name: String,
    val mimeType: String,
    val sizeBytes: Long,
    val dateModifiedSec: Long,
    val folder: String,
    val kind: String,
    val status: String,
    val source: String,
    val uriString: String,
    val sha256: String?,
    val detectedMimeType: String = "",
    val integrity: String = IntegrityStatus.UNKNOWN.name,
    val integrityDetail: String = "",
    val effectiveSizeBytes: Long = 0,
    val carveSourceUri: String? = null,
    val carveOffset: Long = 0,
    val carveLength: Long = 0,
    val lastScanRun: Int = 0,
)

/** Lightweight projection used to skip re-analyzing/re-hashing unchanged files on incremental rescan. */
data class CachedFileMeta(
    val dedupKey: String,
    val kind: String,
    val detectedMimeType: String,
    val integrity: String,
    val integrityDetail: String,
    val effectiveSizeBytes: Long,
    val sha256: String?,
)

@Entity(tableName = "recovery_history")
data class RecoveryRecordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val fileName: String,
    val sizeBytes: Long,
    val recoveredAtMs: Long,
    val success: Boolean,
    val message: String,
)

fun ScannedFile.toEntity() = ScannedFileEntity(
    dedupKey = dedupKey,
    name = name,
    mimeType = mimeType,
    sizeBytes = sizeBytes,
    dateModifiedSec = dateModifiedSec,
    folder = folder,
    kind = kind.name,
    status = status.name,
    source = source.name,
    uriString = uriString,
    sha256 = sha256,
    detectedMimeType = detectedMimeType,
    integrity = integrity.name,
    integrityDetail = integrityDetail,
    effectiveSizeBytes = effectiveSizeBytes,
    carveSourceUri = carveSourceUri,
    carveOffset = carveOffset,
    carveLength = carveLength,
    lastScanRun = lastScanRun,
)

fun ScannedFileEntity.toDomain() = ScannedFile(
    dedupKey = dedupKey,
    name = name,
    mimeType = mimeType,
    sizeBytes = sizeBytes,
    dateModifiedSec = dateModifiedSec,
    folder = folder,
    kind = runCatching { FileKind.valueOf(kind) }.getOrDefault(FileKind.OTHER),
    status = runCatching { FileStatus.valueOf(status) }.getOrDefault(FileStatus.INDEXED),
    source = runCatching { FileSource.valueOf(source) }.getOrDefault(FileSource.MEDIASTORE),
    uriString = uriString,
    sha256 = sha256,
    detectedMimeType = detectedMimeType,
    integrity = runCatching { IntegrityStatus.valueOf(integrity) }
        .getOrDefault(IntegrityStatus.UNKNOWN),
    integrityDetail = integrityDetail,
    effectiveSizeBytes = if (effectiveSizeBytes > 0) effectiveSizeBytes else sizeBytes,
    carveSourceUri = carveSourceUri,
    carveOffset = carveOffset,
    carveLength = carveLength,
    lastScanRun = lastScanRun,
)

fun RecoveryRecord.toEntity() = RecoveryRecordEntity(
    id = id,
    fileName = fileName,
    sizeBytes = sizeBytes,
    recoveredAtMs = recoveredAtMs,
    success = success,
    message = message,
)

fun RecoveryRecordEntity.toDomain() = RecoveryRecord(
    id = id,
    fileName = fileName,
    sizeBytes = sizeBytes,
    recoveredAtMs = recoveredAtMs,
    success = success,
    message = message,
)

@Dao
interface ScannedFileDao {
    @Query("SELECT * FROM scanned_files ORDER BY dateModifiedSec DESC")
    fun observeAll(): Flow<List<ScannedFileEntity>>

    @Query("SELECT * FROM scanned_files WHERE dedupKey = :key LIMIT 1")
    suspend fun byKey(key: String): ScannedFileEntity?

    @Query(
        "SELECT dedupKey, kind, detectedMimeType, integrity, integrityDetail, effectiveSizeBytes, sha256 " +
            "FROM scanned_files WHERE lastScanRun >= 0",
    )
    suspend fun loadCachedMeta(): List<CachedFileMeta>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(files: List<ScannedFileEntity>)

    @Query("DELETE FROM scanned_files")
    suspend fun clearAll()

    @Query("SELECT COUNT(*) FROM scanned_files")
    suspend fun count(): Int

    @Query("SELECT COUNT(*) FROM scanned_files WHERE status = :status")
    suspend fun countByStatus(status: String): Int

    @Query("SELECT MAX(lastScanRun) FROM scanned_files WHERE lastScanRun >= 0")
    suspend fun maxScanRun(): Int?

    /** Incremental rescan: drop rows from previous runs (carved entries use run -1 and survive). */
    @Query("DELETE FROM scanned_files WHERE lastScanRun >= 0 AND lastScanRun != :runId")
    suspend fun deleteStale(runId: Int)
}

@Dao
interface RecoveryHistoryDao {
    @Query("SELECT * FROM recovery_history ORDER BY recoveredAtMs DESC")
    fun observeAll(): Flow<List<RecoveryRecordEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(records: List<RecoveryRecordEntity>)
}

val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE scanned_files ADD COLUMN detectedMimeType TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE scanned_files ADD COLUMN integrity TEXT NOT NULL DEFAULT 'UNKNOWN'")
        db.execSQL("ALTER TABLE scanned_files ADD COLUMN integrityDetail TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE scanned_files ADD COLUMN effectiveSizeBytes INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE scanned_files ADD COLUMN carveSourceUri TEXT")
        db.execSQL("ALTER TABLE scanned_files ADD COLUMN carveOffset INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE scanned_files ADD COLUMN carveLength INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE scanned_files ADD COLUMN lastScanRun INTEGER NOT NULL DEFAULT 0")
        db.execSQL("UPDATE scanned_files SET effectiveSizeBytes = sizeBytes")
    }
}

val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE INDEX IF NOT EXISTS index_scanned_files_dateModifiedSec ON scanned_files(dateModifiedSec)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_scanned_files_status ON scanned_files(status)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_scanned_files_lastScanRun ON scanned_files(lastScanRun)")
    }
}

@Database(
    entities = [ScannedFileEntity::class, RecoveryRecordEntity::class],
    version = 3,
    exportSchema = false,
)
abstract class Mo3taRecoverDatabase : RoomDatabase() {
    abstract fun scannedFileDao(): ScannedFileDao
    abstract fun recoveryHistoryDao(): RecoveryHistoryDao
}

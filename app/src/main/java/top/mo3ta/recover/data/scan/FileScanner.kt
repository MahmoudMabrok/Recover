package top.mo3ta.recover.data.scan

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import top.mo3ta.recover.data.analyze.FileIntegrityAnalyzer
import top.mo3ta.recover.data.carve.SignatureCarver
import top.mo3ta.recover.data.classify.FileClassifier
import top.mo3ta.recover.data.db.ScannedFileDao
import top.mo3ta.recover.data.db.toEntity
import top.mo3ta.recover.data.model.FileKind
import top.mo3ta.recover.data.model.FileSource
import top.mo3ta.recover.data.model.FileStatus
import top.mo3ta.recover.data.model.IntegrityStatus
import top.mo3ta.recover.data.model.ScanProgress
import top.mo3ta.recover.data.model.ScannedFile
import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale

/**
 * Orchestrates scans:
 *  - Incremental: rows keep the scan-run id that produced them; a *completed*
 *    scan prunes rows from older runs (carved entries use run -1 and survive).
 *  - MediaStore first, then SAF folders, deduplicated by name+size+date.
 *  - Optional deep analysis (magic bytes + end-marker search) per file.
 *  - Optional disk-image carving ([carveImage]) for Phase-4 non-root recovery.
 */
class FileScanner(
    private val context: Context,
    private val dao: ScannedFileDao,
) {
    private val mediaStoreScanner = MediaStoreScanner(context)
    private val safScanner = SafScanner(context)

    fun scan(
        folderUris: Collection<String>,
        includeHidden: Boolean,
        computeHashes: Boolean,
        deepAnalyze: Boolean,
    ): Flow<ScanProgress> = flow {
        val runId = (dao.maxScanRun() ?: 0) + 1
        val seen = mutableSetOf<String>()
        var found = 0

        fun accept(raw: ScannedFile) {
            if (!seen.add(raw.dedupKey)) return
            var file = raw.copy(lastScanRun = runId)
            if (deepAnalyze) {
                file = analyze(file)
            }
            if (computeHashes) {
                file = file.copy(sha256 = sha256Of(file.uriString))
            }
            // Insert immediately so a cancelled scan still leaves usable partial results.
            pendingBuffer += file.toEntity()
            found++
            if (pendingBuffer.size >= INSERT_CHUNK) {
                // Cannot suspend from the MediaStore callback; flushed below between sources.
            }
        }

        emit(ScanProgress(found, "Scanning media library…"))
        mediaStoreScanner.scan { file -> accept(file) }
        flushPending()
        emit(ScanProgress(found, "Scanning selected folders…"))
        currentCoroutineContext().ensureActive()

        folderUris.forEach { uriString ->
            val uri = Uri.parse(uriString)
            safScanner.scanTree(uri, includeHidden) { file ->
                if (includeHidden || file.status != FileStatus.HIDDEN) {
                    accept(file)
                }
            }
            flushPending()
            currentCoroutineContext().ensureActive()
            emit(ScanProgress(found, "Scanning selected folders…"))
        }

        flushPending()
        dao.deleteStale(runId)
        emit(ScanProgress(found, "Done"))
    }.flowOn(Dispatchers.IO)

    private val pendingBuffer = mutableListOf<top.mo3ta.recover.data.db.ScannedFileEntity>()

    private suspend fun flushPending() {
        if (pendingBuffer.isNotEmpty()) {
            dao.insertAll(pendingBuffer.toList())
            pendingBuffer.clear()
        }
    }

    private fun analyze(file: ScannedFile): ScannedFile {
        if (file.source == FileSource.CARVED_IMAGE) return file
        val uri = Uri.parse(file.uriString)
        var stream: InputStream? = null
        return try {
            stream = context.contentResolver.openInputStream(uri) ?: return file
            val analysis = FileIntegrityAnalyzer.analyzeStream(
                input = stream,
                name = file.name,
                declaredMime = file.mimeType,
                sizeBytes = file.sizeBytes,
                deepScan = true,
            )
            val detected = analysis.detectedMimeType
            val correctedKind = if (detected.isNotBlank()) {
                FileClassifier.kindFromMime(detected, file.name)
            } else {
                file.kind
            }
            file.copy(
                kind = correctedKind,
                detectedMimeType = detected,
                integrity = analysis.integrity,
                integrityDetail = analysis.detail,
                effectiveSizeBytes = if (analysis.effectiveSizeBytes > 0) {
                    analysis.effectiveSizeBytes
                } else {
                    file.sizeBytes
                },
            )
        } catch (e: Exception) {
            file
        } finally {
            stream?.close()
        }
    }

    /**
     * Phase 4 (non-root): carve a user-picked disk image file for embedded
     * media/documents. Inserts carved entries (run = -1) and returns how many
     * were found. [onProgress] receives (bytesScanned, candidatesFound).
     */
    suspend fun carveImage(
        sourceUriString: String,
        onProgress: (scannedBytes: Long, found: Int) -> Unit,
    ): Int = withContext(Dispatchers.IO) {
        val uri = Uri.parse(sourceUriString)
        val doc = try {
            DocumentFile.fromSingleUri(context, uri)
        } catch (e: Exception) {
            null
        }
        val sourceName = doc?.name ?: "disk-image"
        val sourceModifiedSec = if ((doc?.lastModified() ?: 0L) > 0) doc!!.lastModified() / 1000 else 0L
        val sourceSize = doc?.length() ?: -1L

        val input = context.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("Could not open disk image file")
        val candidates = input.use { stream ->
            SignatureCarver.carve(stream) { scanned, foundCount ->
                onProgress(scanned, foundCount)
            }
        }
        currentCoroutineContext().ensureActive()

        // Refine MP4 lengths by box-walking from each candidate start.
        val refined = candidates.map { candidate ->
            if (candidate.mimeType == "video/mp4" && sourceSize > 0) {
                val refinedLength = refineMp4(uri, candidate.offset, sourceSize)
                if (refinedLength != null && refinedLength > 0) {
                    candidate.copy(
                        length = refinedLength,
                        integrity = IntegrityStatus.OK,
                        detail = "MP4 box structure parsed to end of file",
                    )
                } else {
                    candidate
                }
            } else {
                candidate
            }
        }

        val baseName = sourceName.substringBeforeLast('.', sourceName)
            .replace(Regex("[^A-Za-z0-9_-]"), "_")
            .ifBlank { "carved" }
        val entities = refined.mapIndexed { index, candidate ->
            val ext = extensionForMime(candidate.mimeType)
            val name = "%s_%04d_%08X.%s".format(Locale.ROOT, index + 1, candidate.offset, ext)
            ScannedFile(
                dedupKey = "carve|$sourceUriString|${candidate.offset}|${candidate.mimeType}",
                name = name,
                mimeType = candidate.mimeType,
                sizeBytes = candidate.length,
                dateModifiedSec = sourceModifiedSec,
                folder = "$sourceName (disk image)",
                kind = FileClassifier.kindFromMime(candidate.mimeType, name),
                status = FileStatus.ORPHANED,
                source = FileSource.CARVED_IMAGE,
                uriString = sourceUriString,
                detectedMimeType = candidate.mimeType,
                integrity = candidate.integrity,
                integrityDetail = candidate.detail,
                effectiveSizeBytes = candidate.length,
                carveSourceUri = sourceUriString,
                carveOffset = candidate.offset,
                carveLength = candidate.length,
                lastScanRun = -1,
            ).toEntity()
        }
        if (entities.isNotEmpty()) {
            dao.insertAll(entities)
        }
        onProgress(sourceSize.coerceAtLeast(0), entities.size)
        entities.size
    }

    private fun refineMp4(uri: Uri, offset: Long, sourceSize: Long): Long? {
        var stream: InputStream? = null
        return try {
            stream = context.contentResolver.openInputStream(uri) ?: return null
            FileIntegrityAnalyzer.skipFully(stream, offset)
            FileIntegrityAnalyzer.mp4BoxEnd(stream, sourceSize - offset)
        } catch (e: Exception) {
            null
        } finally {
            stream?.close()
        }
    }

    private fun extensionForMime(mime: String): String = when (mime) {
        "image/jpeg" -> "jpg"
        "image/png" -> "png"
        "application/pdf" -> "pdf"
        "application/zip" -> "zip"
        "video/mp4" -> "mp4"
        else -> "bin"
    }

    private fun sha256Of(uriString: String): String? {
        val uri = Uri.parse(uriString)
        var input: InputStream? = null
        return try {
            input = context.contentResolver.openInputStream(uri) ?: return null
            val digest = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                digest.update(buf, 0, read)
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        } catch (e: Exception) {
            null
        } finally {
            input?.close()
        }
    }

    companion object {
        private const val INSERT_CHUNK = 500
    }
}

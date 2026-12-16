package top.mo3ta.recover.data.scan

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import top.mo3ta.recover.data.analyze.FileIntegrityAnalyzer
import top.mo3ta.recover.data.carve.CarveNaming
import top.mo3ta.recover.data.carve.SignatureCarver
import top.mo3ta.recover.data.classify.FileClassifier
import top.mo3ta.recover.data.db.CachedFileMeta
import top.mo3ta.recover.data.db.ScannedFileDao
import top.mo3ta.recover.data.db.ScannedFileEntity
import top.mo3ta.recover.data.db.toEntity
import top.mo3ta.recover.data.io.HashingInputStream
import top.mo3ta.recover.data.io.SeekableContent
import top.mo3ta.recover.data.model.FileKind
import top.mo3ta.recover.data.model.FileSource
import top.mo3ta.recover.data.model.FileStatus
import top.mo3ta.recover.data.model.IntegrityStatus
import top.mo3ta.recover.data.model.ScanProgress
import top.mo3ta.recover.data.model.ScannedFile
import top.mo3ta.recover.data.perf.PerformanceProfile
import java.io.InputStream
import java.security.MessageDigest

/**
 * High-performance scan & carving orchestrator tuned for low-end devices:
 *  - **Incremental reuse cache**: unchanged files (`dedupKey` already in Room with valid
 *    analysis/hash) skip disk I/O completely, turning rescans from minutes into <1 second.
 *  - **Single-pass fused analysis + SHA-256**: when both `deepAnalyze` and `computeHashes`
 *    are enabled, each file is read ONCE via [HashingInputStream] instead of twice.
 *  - **Seekable tail fast-path**: when hashing is off, healthy JPEG/PNG/PDF/ZIP/GIF files
 *    resolve integrity from their first 64 B + last 64 KB via `lseek` (<1 ms per file).
 *  - **Bounded memory chunked Room flushing**: flushes every [PerformanceProfile.dbInsertChunkSize]
 *    rows and throttles progress emissions so large libraries never spike RAM or flood UI state.
 *  - **O(1)-memory disk-image carving** with cooperative cancellation and O(1) seek refinement.
 */
class FileScanner(
    private val context: Context,
    private val dao: ScannedFileDao,
    private val profile: PerformanceProfile = PerformanceProfile.STANDARD,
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
        val cachedByKey: Map<String, CachedFileMeta> =
            dao.loadCachedMeta().associateBy { it.dedupKey }

        val seen = HashSet<String>(cachedByKey.size.coerceAtLeast(64))
        val pendingBuffer = ArrayList<ScannedFileEntity>(profile.dbInsertChunkSize)
        val scratchBuf = ByteArray(profile.ioBufferBytes)
        var found = 0
        var lastEmitMs = 0L

        suspend fun flushPending() {
            if (pendingBuffer.isNotEmpty()) {
                dao.insertAll(pendingBuffer.toList())
                pendingBuffer.clear()
            }
        }

        suspend fun accept(raw: ScannedFile, phaseLabel: String) {
            if (!seen.add(raw.dedupKey)) return
            val cached = cachedByKey[raw.dedupKey]
            val file = enrichOrReuse(
                raw = raw.copy(lastScanRun = runId),
                cached = cached,
                deepAnalyze = deepAnalyze,
                computeHashes = computeHashes,
                scratchBuf = scratchBuf,
            )
            pendingBuffer += file.toEntity()
            found++
            if (pendingBuffer.size >= profile.dbInsertChunkSize) {
                flushPending()
            }
            val now = SystemClock.elapsedRealtime()
            if (now - lastEmitMs >= PROGRESS_EMIT_INTERVAL_MS) {
                lastEmitMs = now
                emit(ScanProgress(found, phaseLabel))
            }
        }

        emit(ScanProgress(found, "Scanning media library…"))
        mediaStoreScanner.scan { file ->
            accept(file, "Scanning media library…")
        }
        flushPending()
        currentCoroutineContext().ensureActive()

        if (folderUris.isNotEmpty()) {
            emit(ScanProgress(found, "Scanning selected folders…"))
            folderUris.forEach { uriString ->
                val uri = Uri.parse(uriString)
                safScanner.scanTree(uri, includeHidden) { file ->
                    if (includeHidden || file.status != FileStatus.HIDDEN) {
                        accept(file, "Scanning selected folders…")
                    }
                }
                flushPending()
                currentCoroutineContext().ensureActive()
                emit(ScanProgress(found, "Scanning selected folders…"))
            }
        }

        flushPending()
        dao.deleteStale(runId)
        emit(ScanProgress(found, "Done"))
    }.flowOn(Dispatchers.IO)

    /**
     * Reuses cached integrity/hash metadata when the file's `(name, size, dateModified)`
     * identity is unchanged; otherwise performs a single-pass fused analysis + hash (or
     * <1 ms tail fast-path when hashing is off).
     */
    private fun enrichOrReuse(
        raw: ScannedFile,
        cached: CachedFileMeta?,
        deepAnalyze: Boolean,
        computeHashes: Boolean,
        scratchBuf: ByteArray,
    ): ScannedFile {
        if (raw.source == FileSource.CARVED_IMAGE) return raw

        val cachedIntegrityOk = cached != null && (
            !deepAnalyze ||
                cached.integrity != IntegrityStatus.UNKNOWN.name ||
                cached.integrityDetail.isNotBlank()
            )
        val cachedHashOk = cached != null && (!computeHashes || !cached.sha256.isNullOrBlank())

        if (cached != null && cachedIntegrityOk && cachedHashOk) {
            return raw.copy(
                kind = runCatching { FileKind.valueOf(cached.kind) }.getOrDefault(raw.kind),
                detectedMimeType = cached.detectedMimeType,
                integrity = runCatching { IntegrityStatus.valueOf(cached.integrity) }
                    .getOrDefault(IntegrityStatus.UNKNOWN),
                integrityDetail = cached.integrityDetail,
                effectiveSizeBytes = if (cached.effectiveSizeBytes > 0L) {
                    cached.effectiveSizeBytes
                } else {
                    raw.sizeBytes
                },
                sha256 = cached.sha256 ?: raw.sha256,
            )
        }

        val needAnalyze = deepAnalyze && !cachedIntegrityOk
        val needHash = computeHashes && !cachedHashOk

        // Pre-seed any already-cached piece so we don't lose it.
        var result = if (cached != null) {
            raw.copy(
                kind = if (cachedIntegrityOk) {
                    runCatching { FileKind.valueOf(cached.kind) }.getOrDefault(raw.kind)
                } else raw.kind,
                detectedMimeType = if (cachedIntegrityOk) cached.detectedMimeType else "",
                integrity = if (cachedIntegrityOk) {
                    runCatching { IntegrityStatus.valueOf(cached.integrity) }
                        .getOrDefault(IntegrityStatus.UNKNOWN)
                } else IntegrityStatus.UNKNOWN,
                integrityDetail = if (cachedIntegrityOk) cached.integrityDetail else "",
                effectiveSizeBytes = if (cachedIntegrityOk && cached.effectiveSizeBytes > 0L) {
                    cached.effectiveSizeBytes
                } else raw.sizeBytes,
                sha256 = cached.sha256,
            )
        } else {
            raw
        }

        if (!needAnalyze && !needHash) return result

        val uri = Uri.parse(result.uriString)

        // Fast path: deepAnalyze WITHOUT hashing -> read 64 B header + 64 KB tail via lseek!
        if (needAnalyze && !needHash && result.sizeBytes > 0L) {
            val fast = tryTailFastPath(uri, result)
            if (fast != null) {
                return applyAnalysis(result, fast)
            }
        }

        // Hash-only path (deepAnalyze off or already cached).
        if (!needAnalyze && needHash) {
            return result.copy(sha256 = sha256Of(uri, scratchBuf))
        }

        // Single-pass fused path: stream file ONCE for BOTH integrity analysis and SHA-256!
        return try {
            context.contentResolver.openInputStream(uri)?.use { rawStream ->
                if (needHash) {
                    val hashing = HashingInputStream(
                        delegate = rawStream,
                        digest = MessageDigest.getInstance("SHA-256"),
                        skipBufferSize = profile.ioBufferBytes,
                    )
                    val analysis = FileIntegrityAnalyzer.analyzeStream(
                        input = hashing,
                        name = result.name,
                        declaredMime = result.mimeType,
                        sizeBytes = result.sizeBytes,
                        deepScan = true,
                        maxFullScanBytes = profile.maxDeepStreamBytes,
                        ioBufferBytes = profile.ioBufferBytes,
                    )
                    // Drain any unread remainder so SHA-256 covers the complete file.
                    hashing.drainRemaining(scratchBuf)
                    applyAnalysis(result, analysis).copy(sha256 = hashing.hexDigest())
                } else {
                    val analysis = FileIntegrityAnalyzer.analyzeStream(
                        input = rawStream,
                        name = result.name,
                        declaredMime = result.mimeType,
                        sizeBytes = result.sizeBytes,
                        deepScan = true,
                        maxFullScanBytes = profile.maxDeepStreamBytes,
                        ioBufferBytes = profile.ioBufferBytes,
                    )
                    applyAnalysis(result, analysis)
                }
            } ?: result
        } catch (e: Exception) {
            result
        }
    }

    private fun tryTailFastPath(uri: Uri, file: ScannedFile): FileIntegrityAnalyzer.Analysis? {
        return try {
            val header = context.contentResolver.openInputStream(uri)?.use { stream ->
                FileIntegrityAnalyzer.readUpTo(stream, 64)
            } ?: return null
            val tailPair = SeekableContent.readTail(
                context = context,
                uri = uri,
                fileSize = file.sizeBytes,
                tailBytes = profile.ioBufferBytes,
            ) ?: return null
            FileIntegrityAnalyzer.tryFastTailAnalysis(
                header = header,
                tailOffset = tailPair.first,
                tail = tailPair.second,
                name = file.name,
                declaredMime = file.mimeType,
                sizeBytes = file.sizeBytes,
            )
        } catch (e: Exception) {
            null
        }
    }

    private fun applyAnalysis(
        file: ScannedFile,
        analysis: FileIntegrityAnalyzer.Analysis,
    ): ScannedFile {
        val detected = analysis.detectedMimeType
        val correctedKind = if (detected.isNotBlank()) {
            FileClassifier.kindFromMime(detected, file.name)
        } else {
            file.kind
        }
        return file.copy(
            kind = correctedKind,
            detectedMimeType = detected,
            integrity = analysis.integrity,
            integrityDetail = analysis.detail,
            effectiveSizeBytes = if (analysis.effectiveSizeBytes > 0L) {
                analysis.effectiveSizeBytes
            } else {
                file.sizeBytes
            },
        )
    }

    /**
     * Phase 4 (non-root): carve a user-picked disk image file in O(1) memory with
     * cooperative cancellation, chunked DB insertion, and O(1) seek refinement for any
     * truncated ISO-BMFF candidates.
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
        val ctx = currentCoroutineContext()

        val input = context.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("Could not open disk image file")
        val candidates = input.use { stream ->
            SignatureCarver.carve(
                input = stream,
                windowBytes = profile.carveWindowBytes,
                isCancelled = { !ctx.isActive },
                onProgress = { scanned, foundCount ->
                    onProgress(scanned, foundCount)
                },
            )
        }
        ctx.ensureActive()

        // Only run secondary box-walk refinement if an ISO-BMFF entry was flagged truncated
        // (healthy ones are already exact from single-pass box walking!). Uses O(1) seek.
        val refined = candidates.map { candidate ->
            ctx.ensureActive()
            val isIsoBmff = candidate.mimeType == "video/mp4" ||
                candidate.mimeType == "image/heic" ||
                candidate.mimeType == "video/quicktime" ||
                candidate.mimeType == "audio/mp4"
            if (isIsoBmff && candidate.integrity != IntegrityStatus.OK && sourceSize > 0L) {
                val refinedLength = refineMp4(uri, candidate.offset, sourceSize)
                if (refinedLength != null && refinedLength > 0L) {
                    candidate.copy(
                        length = refinedLength,
                        integrity = IntegrityStatus.OK,
                        detail = "ISO-BMFF box structure parsed cleanly ($refinedLength bytes)",
                    )
                } else {
                    candidate
                }
            } else {
                candidate
            }
        }

        val baseName = sourceName.substringBeforeLast('.', sourceName)
        val chunk = ArrayList<ScannedFileEntity>(profile.dbInsertChunkSize)
        var totalInserted = 0
        refined.forEachIndexed { index, candidate ->
            ctx.ensureActive()
            val name = CarveNaming.fileName(baseName, index + 1, candidate.offset, candidate.mimeType)
            chunk += ScannedFile(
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
            totalInserted++
            if (chunk.size >= profile.dbInsertChunkSize) {
                dao.insertAll(chunk.toList())
                chunk.clear()
            }
        }
        if (chunk.isNotEmpty()) {
            dao.insertAll(chunk.toList())
            chunk.clear()
        }
        onProgress(sourceSize.coerceAtLeast(0L), totalInserted)
        totalInserted
    }

    private fun refineMp4(uri: Uri, offset: Long, sourceSize: Long): Long? {
        return try {
            SeekableContent.openAtOffset(context, uri, offset)?.use { stream ->
                FileIntegrityAnalyzer.mp4BoxEnd(stream, sourceSize - offset)
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun sha256Of(uri: Uri, buf: ByteArray): String? {
        var input: InputStream? = null
        return try {
            input = context.contentResolver.openInputStream(uri) ?: return null
            val digest = MessageDigest.getInstance("SHA-256")
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                digest.update(buf, 0, read)
            }
            HashingInputStream.bytesToHex(digest.digest())
        } catch (e: Exception) {
            null
        } finally {
            input?.close()
        }
    }

    companion object {
        private const val PROGRESS_EMIT_INTERVAL_MS = 150L
    }
}

package top.mo3ta.recover.data.recovery

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import top.mo3ta.recover.data.classify.FileClassifier
import top.mo3ta.recover.data.io.HashingInputStream
import top.mo3ta.recover.data.io.SeekableContent
import top.mo3ta.recover.data.model.ScannedFile
import top.mo3ta.recover.data.perf.PerformanceProfile
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * Extracts a carved segment from its disk image into a bounded LRU app cache for
 * thumbnail display or preview playback.
 *
 * Low-end device & performance enhancements:
 *  - Uses [SeekableContent.openAtOffset] for O(1) kernel `lseek()` (instant thumbnailing even
 *    for entries gigabytes deep in a disk image).
 *  - Per-key mutex prevents duplicate concurrent extractions when scrolling rapidly.
 *  - Enforces a bounded LRU cache budget ([PerformanceProfile.maxPreviewCacheBytes]) so low-storage
 *    devices never fill up `/cache`.
 *  - Respects [maxExtractBytes] so scrolling the results grid doesn't extract multi-megabyte
 *    carved images on low-end devices.
 */
object CarvedPreviewCache {

    private val inFlightLocks = ConcurrentHashMap<String, Mutex>()

    suspend fun extract(
        context: Context,
        file: ScannedFile,
        maxExtractBytes: Long = Long.MAX_VALUE,
        profile: PerformanceProfile = PerformanceProfile.STANDARD,
    ): File? = withContext(Dispatchers.IO) {
        val sourceUri = file.carveSourceUri ?: return@withContext null
        if (file.carveLength <= 0L || file.carveLength > maxExtractBytes) return@withContext null

        val key = keyOf(file)
        val mutex = inFlightLocks.computeIfAbsent(key) { Mutex() }
        mutex.withLock {
            val ext = FileClassifier.extensionOf(file.name).ifBlank { "bin" }
            val dir = File(context.cacheDir, "carved-preview").apply { mkdirs() }
            val out = File(dir, "$key.$ext")
            if (out.exists() && out.length() == file.carveLength) {
                out.setLastModified(System.currentTimeMillis())
                return@withLock out
            }

            val tmp = File(dir, "$key.$ext.tmp")
            try {
                val input = SeekableContent.openAtOffset(context, Uri.parse(sourceUri), file.carveOffset)
                    ?: return@withLock null
                input.use { ins ->
                    tmp.outputStream().use { output ->
                        var remaining = file.carveLength
                        val buffer = ByteArray(profile.ioBufferBytes)
                        while (remaining > 0L) {
                            val toRead = minOf(buffer.size.toLong(), remaining).toInt()
                            val read = ins.read(buffer, 0, toRead)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            remaining -= read
                        }
                        output.flush()
                    }
                }
                if (tmp.renameTo(out)) {
                    evictLru(dir, profile.maxPreviewCacheBytes, keep = out)
                    out
                } else {
                    tmp.delete()
                    null
                }
            } catch (e: Exception) {
                tmp.delete()
                out.delete()
                null
            }
        }
    }

    /** Removes cached segments (used when scan results are cleared). */
    suspend fun clear(context: Context) = withContext(Dispatchers.IO) {
        inFlightLocks.clear()
        File(context.cacheDir, "carved-preview").deleteRecursively()
    }

    /** Evicts oldest cache files until directory size is within [maxBytes]. */
    internal fun evictLru(dir: File, maxBytes: Long, keep: File? = null) {
        val files = dir.listFiles()?.filter { it.isFile } ?: return
        var total = files.sumOf { it.length() }
        if (total <= maxBytes) return
        val sorted = files.sortedBy { it.lastModified() }
        for (candidate in sorted) {
            if (total <= maxBytes) break
            if (keep != null && candidate == keep) continue
            val len = candidate.length()
            if (candidate.delete()) {
                total -= len
            }
        }
    }

    private fun keyOf(file: ScannedFile): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(file.dedupKey.toByteArray())
        return HashingInputStream.bytesToHex(digest).take(24) + "-${file.carveLength}"
    }
}

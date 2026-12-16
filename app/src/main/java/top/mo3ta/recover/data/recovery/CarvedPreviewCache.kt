package top.mo3ta.recover.data.recovery

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.mo3ta.recover.data.analyze.FileIntegrityAnalyzer
import top.mo3ta.recover.data.classify.FileClassifier
import top.mo3ta.recover.data.model.ScannedFile
import java.io.File
import java.security.MessageDigest

/**
 * Extracts a carved segment from its disk image into the app cache so it can be
 * shown in a thumbnail or played back before the user recovers it. Cache files
 * are keyed by the carved entry's identity and size, so re-extraction is cheap
 * and stale segments are never reused.
 */
object CarvedPreviewCache {

    suspend fun extract(context: Context, file: ScannedFile): File? = withContext(Dispatchers.IO) {
        val sourceUri = file.carveSourceUri ?: return@withContext null
        if (file.carveLength <= 0) return@withContext null
        val ext = FileClassifier.extensionOf(file.name).ifBlank { "bin" }
        val dir = File(context.cacheDir, "carved-preview").apply { mkdirs() }
        val out = File(dir, "${keyOf(file)}.$ext")
        if (out.exists() && out.length() == file.carveLength) return@withContext out

        try {
            context.contentResolver.openInputStream(Uri.parse(sourceUri))?.use { input ->
                FileIntegrityAnalyzer.skipFully(input, file.carveOffset)
                out.outputStream().use { output ->
                    var remaining = file.carveLength
                    val buffer = ByteArray(64 * 1024)
                    while (remaining > 0) {
                        val toRead = minOf(buffer.size.toLong(), remaining).toInt()
                        val read = input.read(buffer, 0, toRead)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        remaining -= read
                    }
                    output.flush()
                }
            } ?: return@withContext null
            out
        } catch (e: Exception) {
            out.delete()
            null
        }
    }

    /** Removes cached segments (used when scan results are cleared). */
    suspend fun clear(context: Context) = withContext(Dispatchers.IO) {
        File(context.cacheDir, "carved-preview").deleteRecursively()
    }

    private fun keyOf(file: ScannedFile): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(file.dedupKey.toByteArray())
        return digest.joinToString("") { "%02x".format(it) }.take(24) + "-${file.carveLength}"
    }
}

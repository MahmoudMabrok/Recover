package top.mo3ta.recover.data.recovery

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import top.mo3ta.recover.data.analyze.FileIntegrityAnalyzer
import top.mo3ta.recover.data.classify.FileClassifier
import top.mo3ta.recover.data.model.FileSource
import top.mo3ta.recover.data.model.RecoveryRecord
import top.mo3ta.recover.data.model.ScannedFile

data class RecoveryProgress(
    val done: Int = 0,
    val total: Int = 0,
    val currentName: String = "",
)

/**
 * Copies selected files into `<destination>/Mo3ta-Recover/` via SAF.
 * Originals are never moved or deleted. Name collisions get a numeric suffix;
 * existing recovered files are never overwritten.
 */
class RecoveryEngine(private val context: Context) {

    /** Last recovery run's records, consumed by the ViewModel after the flow completes. */
    @Volatile
    var lastRecords: List<RecoveryRecord> = emptyList()
        private set

    suspend fun recoverAll(
        files: List<ScannedFile>,
        destinationTreeUriString: String,
        onProgress: (RecoveryProgress) -> Unit,
    ): List<RecoveryRecord> = withContext(Dispatchers.IO) {
        val records = mutableListOf<RecoveryRecord>()
        val destination = recoverDestination(destinationTreeUriString) { message ->
            records += RecoveryRecord(
                fileName = "",
                sizeBytes = 0,
                recoveredAtMs = System.currentTimeMillis(),
                success = false,
                message = message,
            )
        } ?: run {
            lastRecords = records
            return@withContext records
        }

        val existingNames = destination.listFiles().mapNotNull { it.name }.toMutableSet()
        var done = 0
        onProgress(RecoveryProgress(0, files.size, ""))
        for (file in files) {
            currentCoroutineContext().ensureActive()
            onProgress(RecoveryProgress(done, files.size, file.name))
            val record = copyOne(file, destination, existingNames)
            records += record
            done++
            onProgress(RecoveryProgress(done, files.size, file.name))
        }
        lastRecords = records
        records
    }

    private fun recoverDestination(
        destinationTreeUriString: String,
        onError: (String) -> Unit,
    ): DocumentFile? {
        val tree = try {
            DocumentFile.fromTreeUri(context, Uri.parse(destinationTreeUriString))
        } catch (e: Exception) {
            null
        }
        if (tree == null || !tree.canWrite()) {
            onError("Destination folder is not writable: $destinationTreeUriString")
            return null
        }
        val existing = tree.findFile(RECOVERY_FOLDER)
        if (existing != null && existing.isDirectory) return existing
        return tree.createDirectory(RECOVERY_FOLDER)
    }

    private fun copyOne(
        file: ScannedFile,
        destination: DocumentFile,
        existingNames: MutableSet<String>,
    ): RecoveryRecord {
        val now = System.currentTimeMillis()
        val mime = file.mimeType.ifBlank { "application/octet-stream" }
        val targetName = FileClassifier.uniqueFileName(file.name) { it in existingNames }
        val target = try {
            destination.createFile(mime, targetName)
        } catch (e: Exception) {
            null
        }
        if (target == null) {
            return RecoveryRecord(
                fileName = file.name,
                sizeBytes = file.sizeBytes,
                recoveredAtMs = now,
                success = false,
                message = "Could not create '$targetName' in destination folder",
            )
        }
        existingNames += targetName

        val isCarved = file.source == FileSource.CARVED_IMAGE && !file.carveSourceUri.isNullOrBlank()
        val sourceUriString = if (isCarved) file.carveSourceUri!! else file.uriString
        val input = try {
            context.contentResolver.openInputStream(Uri.parse(sourceUriString))
        } catch (e: Exception) {
            null
        }
        if (input == null) {
            return RecoveryRecord(
                fileName = file.name,
                sizeBytes = file.sizeBytes,
                recoveredAtMs = now,
                success = false,
                message = "Source file is no longer readable (permission revoked or deleted)",
            )
        }

        return try {
            val output = context.contentResolver.openOutputStream(target.uri)
                ?: throw IllegalStateException("No output stream for destination")
            input.use { ins ->
                if (isCarved && file.carveOffset > 0) {
                    FileIntegrityAnalyzer.skipFully(ins, file.carveOffset)
                }
                // Carved entries: copy exactly the carved segment. Normal files:
                // copy only up to the analysed effective size (trims trailing garbage).
                var remaining = when {
                    isCarved && file.carveLength > 0 -> file.carveLength
                    file.effectiveSizeBytes > 0 -> file.effectiveSizeBytes
                    else -> Long.MAX_VALUE
                }
                output.use { outs ->
                    val buffer = ByteArray(64 * 1024)
                    while (remaining > 0) {
                        val toRead = minOf(buffer.size.toLong(), remaining).toInt()
                        val read = ins.read(buffer, 0, toRead)
                        if (read <= 0) break
                        outs.write(buffer, 0, read)
                        remaining -= read
                    }
                    outs.flush()
                }
            }
            val trimmedNote = if (!isCarved &&
                file.effectiveSizeBytes in 1 until file.sizeBytes
            ) {
                " (trimmed ${file.sizeBytes - file.effectiveSizeBytes} trailing byte(s))"
            } else {
                ""
            }
            val verifyNote = if (isCarved) {
                verifyCarvedCopy(file, target.uri)
            } else {
                verifyCopy(sourceHash = file.sha256, targetUri = target.uri)
            }
            RecoveryRecord(
                fileName = targetName,
                sizeBytes = file.sizeBytes,
                recoveredAtMs = now,
                success = true,
                message = "Recovered to Mo3ta-Recover/$targetName$trimmedNote$verifyNote",
            )
        } catch (e: Exception) {
            RecoveryRecord(
                fileName = file.name,
                sizeBytes = file.sizeBytes,
                recoveredAtMs = now,
                success = false,
                message = e.message ?: "Copy failed",
            )
        }
    }

    /**
     * Re-reads the freshly written copy and compares its SHA-256 with the
     * source hash (only available when hashing is enabled). Returns a short
     * suffix for the recovery message.
     */
    private fun verifyCopy(sourceHash: String?, targetUri: Uri): String {
        if (sourceHash.isNullOrBlank()) return ""
        val actual = sha256Of(targetUri) ?: return " · copy written (could not verify)"
        return if (actual.equals(sourceHash, ignoreCase = true)) {
            " · SHA-256 verified"
        } else {
            " · checksum mismatch (copy may be incomplete)"
        }
    }

    /**
     * Carved entries have no pre-computed hash (the segment is generated on the
     * fly), so verification compares the written copy's size with the carved
     * segment length.
     */
    private fun verifyCarvedCopy(file: ScannedFile, targetUri: Uri): String {
        if (file.carveLength <= 0) return ""
        val written = try {
            DocumentFile.fromSingleUri(context, targetUri)?.length() ?: -1L
        } catch (e: Exception) {
            -1L
        }
        return when {
            written < 0 -> " · copy written (could not verify)"
            written == file.carveLength -> " · segment verified (${file.carveLength} bytes)"
            else -> " · length mismatch (expected ${file.carveLength}, wrote $written)"
        }
    }

    private fun sha256Of(uri: Uri): String? {
        var input: java.io.InputStream? = null
        return try {
            input = context.contentResolver.openInputStream(uri) ?: return null
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        } catch (e: Exception) {
            null
        } finally {
            input?.close()
        }
    }

    companion object {
        const val RECOVERY_FOLDER = "Mo3ta-Recover"
    }
}

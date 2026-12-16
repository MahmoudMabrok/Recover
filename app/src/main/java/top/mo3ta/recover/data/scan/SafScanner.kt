package top.mo3ta.recover.data.scan

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import top.mo3ta.recover.data.classify.FileClassifier
import top.mo3ta.recover.data.model.FileSource
import top.mo3ta.recover.data.model.ScannedFile

/**
 * High-speed iterative SAF folder scanner backed directly by [DocumentsContract] queries.
 *
 * Compared to `DocumentFile.listFiles()` (which triggers 6–7 separate IPC `ContentResolver`
 * queries *per file* for name/mime/size/lastModified/isDirectory), querying
 * [DocumentsContract.buildChildDocumentsUriUsingTree] fetches all metadata for an entire
 * directory in **1 IPC call**, making folder scans 10×–50× faster on low-end devices.
 */
class SafScanner(private val context: Context) {

    private data class DirEntry(
        val documentId: String,
        val displayFolder: String,
        val depth: Int,
    )

    suspend fun scanTree(
        treeUri: Uri,
        includeHidden: Boolean,
        onFile: suspend (ScannedFile) -> Unit,
    ) {
        val rootDocId = try {
            DocumentsContract.getTreeDocumentId(treeUri)
        } catch (e: Exception) {
            return
        }
        val rootName = queryRootName(treeUri, rootDocId)
            .ifBlank { rootDocId.substringAfterLast('/').substringAfterLast(':') }

        val queue = ArrayDeque<DirEntry>()
        val visitedDirs = HashSet<String>()
        queue.addLast(DirEntry(documentId = rootDocId, displayFolder = rootName, depth = 0))
        visitedDirs.add(rootDocId)

        while (queue.isNotEmpty()) {
            currentCoroutineContext().ensureActive()
            val dir = queue.removeFirst()
            if (dir.depth > MAX_DEPTH) continue

            val childrenUri = try {
                DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, dir.documentId)
            } catch (e: Exception) {
                continue
            }

            val cursor = try {
                context.contentResolver.query(childrenUri, CHILD_PROJECTION, null, null, null)
            } catch (e: Exception) {
                null
            } ?: continue

            // Collect files & subdirectories from the cursor cleanly, then release the cursor
            // before descending so we never keep multiple cursors open simultaneously.
            val subDirs = ArrayList<DirEntry>()
            val files = ArrayList<ScannedFile>()
            cursor.use { c ->
                val idCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val sizeCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                val modCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                if (idCol < 0 || nameCol < 0) return@use

                while (c.moveToNext()) {
                    val docId = c.getString(idCol) ?: continue
                    val name = c.getString(nameCol) ?: continue
                    if (!includeHidden && FileClassifier.isHidden(name)) continue
                    val mime = if (mimeCol >= 0) c.getString(mimeCol).orEmpty() else ""

                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        if (dir.depth + 1 <= MAX_DEPTH && visitedDirs.add(docId)) {
                            subDirs += DirEntry(
                                documentId = docId,
                                displayFolder = name,
                                depth = dir.depth + 1,
                            )
                        }
                    } else {
                        val size = if (sizeCol >= 0 && !c.isNull(sizeCol)) c.getLong(sizeCol) else 0L
                        val modMs = if (modCol >= 0 && !c.isNull(modCol)) c.getLong(modCol) else 0L
                        val modifiedSec = if (modMs > 0L) modMs / 1000L else 0L
                        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                        files += ScannedFile(
                            dedupKey = FileClassifier.dedupKey(name, size, modifiedSec),
                            name = name,
                            mimeType = mime,
                            sizeBytes = size,
                            dateModifiedSec = modifiedSec,
                            folder = dir.displayFolder,
                            kind = FileClassifier.kindFromMime(mime, name),
                            status = FileClassifier.statusFor(
                                name = name,
                                trashed = false,
                                inMediaStore = false,
                            ),
                            source = FileSource.SAF_FOLDER,
                            uriString = docUri.toString(),
                        )
                    }
                }
            }

            for (file in files) {
                currentCoroutineContext().ensureActive()
                onFile(file)
            }
            for (sub in subDirs) {
                queue.addLast(sub)
            }
        }
    }

    private fun queryRootName(treeUri: Uri, rootDocId: String): String {
        val docUri = try {
            DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId)
        } catch (e: Exception) {
            return ""
        }
        return try {
            context.contentResolver.query(
                docUri,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { c ->
                if (c.moveToFirst()) c.getString(0).orEmpty() else ""
            }.orEmpty()
        } catch (e: Exception) {
            ""
        }
    }

    companion object {
        private const val MAX_DEPTH = 6
        private val CHILD_PROJECTION = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
    }
}

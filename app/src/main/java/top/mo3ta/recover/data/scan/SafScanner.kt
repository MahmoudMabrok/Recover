package top.mo3ta.recover.data.scan

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import top.mo3ta.recover.data.classify.FileClassifier
import top.mo3ta.recover.data.model.FileSource
import top.mo3ta.recover.data.model.ScannedFile

/**
 * Walks user-picked SAF folders. Files not already seen via MediaStore are
 * reported as ORPHANED (present on disk, missing from the media index) or
 * HIDDEN when the name starts with a dot.
 */
class SafScanner(private val context: Context) {

    fun scanTree(treeUri: Uri, includeHidden: Boolean, onFile: (ScannedFile) -> Unit) {
        val root = try {
            DocumentFile.fromTreeUri(context, treeUri)
        } catch (e: Exception) {
            null
        } ?: return
        walk(root, depth = 0, includeHidden = includeHidden, onFile = onFile)
    }

    private fun walk(
        dir: DocumentFile,
        depth: Int,
        includeHidden: Boolean,
        onFile: (ScannedFile) -> Unit,
    ) {
        if (depth > MAX_DEPTH) return
        val children = try {
            dir.listFiles()
        } catch (e: Exception) {
            emptyArray<DocumentFile>()
        }
        for (child in children) {
            val name = child.name ?: continue
            if (child.isDirectory) {
                if (!includeHidden && FileClassifier.isHidden(name)) continue
                walk(child, depth + 1, includeHidden, onFile)
            } else if (child.isFile) {
                if (!includeHidden && FileClassifier.isHidden(name)) continue
                val size = child.length()
                val modifiedSec = if (child.lastModified() > 0) child.lastModified() / 1000 else 0L
                val mime = child.type.orEmpty()
                onFile(
                    ScannedFile(
                        dedupKey = FileClassifier.dedupKey(name, size, modifiedSec),
                        name = name,
                        mimeType = mime,
                        sizeBytes = size,
                        dateModifiedSec = modifiedSec,
                        folder = dir.name.orEmpty(),
                        kind = FileClassifier.kindFromMime(mime, name),
                        status = FileClassifier.statusFor(
                            name = name,
                            trashed = false,
                            inMediaStore = false,
                        ),
                        source = FileSource.SAF_FOLDER,
                        uriString = child.uri.toString(),
                    )
                )
            }
        }
    }

    companion object {
        private const val MAX_DEPTH = 6
    }
}

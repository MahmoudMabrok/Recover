package top.mo3ta.recover.data.scan

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import top.mo3ta.recover.data.classify.FileClassifier
import top.mo3ta.recover.data.model.FileSource
import top.mo3ta.recover.data.model.ScannedFile

/**
 * Queries MediaStore for images, videos, audio and non-media files (documents).
 * Trash state (IS_TRASHED) is only available on API 30+; on older versions trashed
 * items simply appear as normal indexed files.
 */
class MediaStoreScanner(private val context: Context) {

    fun scan(onFile: (ScannedFile) -> Unit) {
        queryCollection(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, onFile)
        queryCollection(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, onFile)
        queryCollection(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, onFile)
        queryDocuments(onFile)
    }

    private fun queryCollection(collection: Uri, onFile: (ScannedFile) -> Unit) {
        val projection = mutableListOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_MODIFIED,
            MediaStore.MediaColumns.BUCKET_DISPLAY_NAME,
        )
        if (Build.VERSION.SDK_INT >= 29) {
            projection += MediaStore.MediaColumns.RELATIVE_PATH
        }
        if (Build.VERSION.SDK_INT >= 30) {
            projection += MediaStore.MediaColumns.IS_TRASHED
        }

        val cursor = try {
            context.contentResolver.query(
                collection,
                projection.toTypedArray(),
                null,
                null,
                "${MediaStore.MediaColumns.DATE_MODIFIED} DESC",
            )
        } catch (e: Exception) {
            null
        } ?: return

        cursor.use {
            val idCol = it.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            val nameCol = it.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
            val mimeCol = it.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
            val sizeCol = it.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
            val dateCol = it.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
            val bucketCol = it.getColumnIndex(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME)
            val relativeCol = if (Build.VERSION.SDK_INT >= 29) {
                it.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
            } else -1
            val trashedCol = if (Build.VERSION.SDK_INT >= 30) {
                it.getColumnIndex(MediaStore.MediaColumns.IS_TRASHED)
            } else -1

            while (it.moveToNext()) {
                val name = it.getString(nameCol) ?: continue
                val size = if (it.isNull(sizeCol)) 0L else it.getLong(sizeCol)
                val mime = it.getString(mimeCol).orEmpty()
                val modified = if (it.isNull(dateCol)) 0L else it.getLong(dateCol)
                val trashed = trashedCol >= 0 && it.getInt(trashedCol) != 0
                val folder = when {
                    relativeCol >= 0 && !it.isNull(relativeCol) -> it.getString(relativeCol)
                    bucketCol >= 0 && !it.isNull(bucketCol) -> it.getString(bucketCol)
                    else -> ""
                }.orEmpty()
                val uri = ContentUris.withAppendedId(collection, it.getLong(idCol))
                onFile(
                    ScannedFile(
                        dedupKey = FileClassifier.dedupKey(name, size, modified),
                        name = name,
                        mimeType = mime,
                        sizeBytes = size,
                        dateModifiedSec = modified,
                        folder = folder,
                        kind = FileClassifier.kindFromMime(mime, name),
                        status = FileClassifier.statusFor(name, trashed, inMediaStore = true),
                        source = FileSource.MEDIASTORE,
                        uriString = uri.toString(),
                    )
                )
            }
        }
    }

    /**
     * Non-media files (documents, downloads) via the Files collection.
     *
     * Note: on Android 13+ non-media files in shared storage are only visible to
     * apps holding `MANAGE_EXTERNAL_STORAGE`; media/visual permissions do not
     * cover PDFs in Download. This query therefore returns what the platform
     * exposes and is complemented by SAF folder scanning (the Download
     * quick-pick) for full document coverage.
     */
    private fun queryDocuments(onFile: (ScannedFile) -> Unit) {
        val collection = MediaStore.Files.getContentUri("external")
        val projection = mutableListOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.MIME_TYPE,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.DATE_MODIFIED,
            MediaStore.Files.FileColumns.BUCKET_DISPLAY_NAME,
        )
        if (Build.VERSION.SDK_INT >= 29) {
            projection += MediaStore.Files.FileColumns.RELATIVE_PATH
        }
        if (Build.VERSION.SDK_INT >= 30) {
            projection += MediaStore.Files.FileColumns.IS_TRASHED
        }

        // MEDIA_TYPE_NONE covers most documents; some providers report a media
        // type for documents, so also match common document MIME types.
        val selection = buildString {
            append("${MediaStore.Files.FileColumns.MEDIA_TYPE} = ?")
            if (documentMimeTypes.isNotEmpty()) {
                append(" OR ${MediaStore.Files.FileColumns.MIME_TYPE} IN (")
                append(documentMimeTypes.joinToString(",") { "?" })
                append(")")
            }
        }
        val selectionArgs = (listOf(MediaStore.Files.FileColumns.MEDIA_TYPE_NONE.toString()) +
            documentMimeTypes).toTypedArray()
        val cursor = try {
            context.contentResolver.query(
                collection,
                projection.toTypedArray(),
                selection,
                selectionArgs,
                "${MediaStore.Files.FileColumns.DATE_MODIFIED} DESC",
            )
        } catch (e: Exception) {
            null
        } ?: return

        cursor.use {
            val idCol = it.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
            val nameCol = it.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
            val mimeCol = it.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MIME_TYPE)
            val sizeCol = it.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE)
            val dateCol = it.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_MODIFIED)
            val bucketCol = it.getColumnIndex(MediaStore.Files.FileColumns.BUCKET_DISPLAY_NAME)
            val relativeCol = if (Build.VERSION.SDK_INT >= 29) {
                it.getColumnIndex(MediaStore.Files.FileColumns.RELATIVE_PATH)
            } else -1
            val trashedCol = if (Build.VERSION.SDK_INT >= 30) {
                it.getColumnIndex(MediaStore.MediaColumns.IS_TRASHED)
            } else -1

            while (it.moveToNext()) {
                val name = it.getString(nameCol) ?: continue
                val size = if (it.isNull(sizeCol)) 0L else it.getLong(sizeCol)
                if (size <= 0L) continue
                val mime = it.getString(mimeCol).orEmpty()
                val modified = if (it.isNull(dateCol)) 0L else it.getLong(dateCol)
                val trashed = trashedCol >= 0 && it.getInt(trashedCol) != 0
                val folder = when {
                    relativeCol >= 0 && !it.isNull(relativeCol) -> it.getString(relativeCol)
                    bucketCol >= 0 && !it.isNull(bucketCol) -> it.getString(bucketCol)
                    else -> ""
                }.orEmpty()
                val uri = ContentUris.withAppendedId(collection, it.getLong(idCol))
                onFile(
                    ScannedFile(
                        dedupKey = FileClassifier.dedupKey(name, size, modified),
                        name = name,
                        mimeType = mime,
                        sizeBytes = size,
                        dateModifiedSec = modified,
                        folder = folder,
                        kind = FileClassifier.kindFromMime(mime, name),
                        status = FileClassifier.statusFor(name, trashed, inMediaStore = true),
                        source = FileSource.MEDIASTORE,
                        uriString = uri.toString(),
                    )
                )
            }
        }
    }

    private companion object {
        /** Document MIME types worth querying even when MediaStore reports a media type. */
        val documentMimeTypes = listOf(
            "application/pdf",
            "text/plain",
            "text/csv",
            "text/rtf",
            "application/rtf",
            "application/msword",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/vnd.ms-excel",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "application/vnd.ms-powerpoint",
            "application/vnd.openxmlformats-officedocument.presentationml.presentation",
            "application/epub+zip",
        )
    }
}

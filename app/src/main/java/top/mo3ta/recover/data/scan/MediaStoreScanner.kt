package top.mo3ta.recover.data.scan

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import top.mo3ta.recover.data.classify.FileClassifier
import top.mo3ta.recover.data.model.FileSource
import top.mo3ta.recover.data.model.ScannedFile

/**
 * Cooperative, suspending MediaStore scanner for images, videos, audio and documents.
 * Uses `suspend (ScannedFile) -> Unit` so callers can flush Room batches incrementally,
 * stream live UI progress, and cancel immediately without buffering huge libraries in RAM.
 */
class MediaStoreScanner(private val context: Context) {

    suspend fun scan(onFile: suspend (ScannedFile) -> Unit) {
        queryCollection(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, onFile)
        queryCollection(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, onFile)
        queryCollection(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, onFile)
        queryDocuments(onFile)
    }

    private suspend fun queryCollection(collection: Uri, onFile: suspend (ScannedFile) -> Unit) {
        currentCoroutineContext().ensureActive()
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

            var rowCount = 0
            while (it.moveToNext()) {
                if ((rowCount++ and 31) == 0) currentCoroutineContext().ensureActive()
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
                    ),
                )
            }
        }
    }

    private suspend fun queryDocuments(onFile: suspend (ScannedFile) -> Unit) {
        currentCoroutineContext().ensureActive()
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

            var rowCount = 0
            while (it.moveToNext()) {
                if ((rowCount++ and 31) == 0) currentCoroutineContext().ensureActive()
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
                    ),
                )
            }
        }
    }

    private companion object {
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

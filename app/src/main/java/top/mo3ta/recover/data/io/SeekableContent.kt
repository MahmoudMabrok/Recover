package top.mo3ta.recover.data.io

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import top.mo3ta.recover.data.analyze.FileIntegrityAnalyzer
import java.io.FileInputStream
import java.io.FilterInputStream
import java.io.InputStream
import java.security.MessageDigest

/**
 * High-performance ContentResolver I/O helpers:
 *  - [openAtOffset] uses kernel `lseek()` via [ParcelFileDescriptor] for O(1) random access
 *    into large disk images, avoiding multi-gigabyte sequential `skipFully` reads.
 *  - [readTail] reads only the final bytes of a seekable file in <1 ms for fast end-marker checks.
 *  - [HashingInputStream] computes SHA-256 inline while streaming so deep analysis and hashing
 *    perform a single disk read pass instead of two.
 */
object SeekableContent {

    /**
     * Opens [uri] positioned at [offset]. Uses O(1) FileChannel seek when supported by the
     * provider, and falls back transparently to [InputStream] + [FileIntegrityAnalyzer.skipFully].
     */
    fun openAtOffset(context: Context, uri: Uri, offset: Long): InputStream? {
        if (offset > 0L) {
            val pfd = try {
                context.contentResolver.openFileDescriptor(uri, "r")
            } catch (_: Exception) {
                null
            }
            if (pfd != null) {
                try {
                    val fis = FileInputStream(pfd.fileDescriptor)
                    fis.channel.position(offset)
                    return PfdBackedInputStream(fis, pfd)
                } catch (_: Exception) {
                    // Non-seekable pipe/socket FD — close PFD and fall back to stream skip.
                    try {
                        pfd.close()
                    } catch (_: Exception) {
                    }
                }
            }
        }
        val stream = try {
            context.contentResolver.openInputStream(uri)
        } catch (_: Exception) {
            null
        } ?: return null
        if (offset > 0L) {
            try {
                val skipped = FileIntegrityAnalyzer.skipFully(stream, offset)
                if (skipped < offset) {
                    stream.close()
                    return null
                }
            } catch (e: Exception) {
                stream.close()
                throw e
            }
        }
        return stream
    }

    /**
     * Reads up to [tailBytes] from the end of a seekable content URI, returning the bytes and
     * their starting offset in the file, or null if the URI is not seekable.
     */
    fun readTail(
        context: Context,
        uri: Uri,
        fileSize: Long,
        tailBytes: Int = 64 * 1024,
    ): Pair<Long, ByteArray>? {
        if (fileSize <= 0L || tailBytes <= 0) return null
        val pfd = try {
            context.contentResolver.openFileDescriptor(uri, "r")
        } catch (_: Exception) {
            null
        } ?: return null
        return try {
            pfd.use { descriptor ->
                FileInputStream(descriptor.fileDescriptor).use { fis ->
                    val channel = fis.channel
                    val actualSize = try {
                        channel.size()
                    } catch (_: Exception) {
                        -1L
                    }
                    if (actualSize <= 0L || actualSize != fileSize) return null
                    val startOffset = (actualSize - tailBytes).coerceAtLeast(0L)
                    val toRead = (actualSize - startOffset).toInt()
                    channel.position(startOffset)
                    val bytes = FileIntegrityAnalyzer.readUpTo(fis, toRead)
                    if (bytes.isEmpty()) null else startOffset to bytes
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    private class PfdBackedInputStream(
        private val delegate: FileInputStream,
        private val pfd: ParcelFileDescriptor,
    ) : FilterInputStream(delegate) {
        override fun close() {
            var first: Throwable? = null
            try {
                delegate.close()
            } catch (t: Throwable) {
                first = t
            }
            try {
                pfd.close()
            } catch (t: Throwable) {
                if (first == null) first = t
            }
            if (first != null) throw first
        }
    }
}

/**
 * Single-pass SHA-256 wrapper stream: updates [digest] on every read/skip so callers can
 * perform integrity analysis and cryptographic hashing in a single I/O pass.
 */
class HashingInputStream(
    delegate: InputStream,
    private val digest: MessageDigest = MessageDigest.getInstance("SHA-256"),
    private val skipBufferSize: Int = 32 * 1024,
) : FilterInputStream(delegate) {

    private var skipBuf: ByteArray? = null

    override fun read(): Int {
        val b = `in`.read()
        if (b >= 0) digest.update(b.toByte())
        return b
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val n = `in`.read(b, off, len)
        if (n > 0) digest.update(b, off, n)
        return n
    }

    override fun skip(n: Long): Long {
        if (n <= 0L) return 0L
        val buf = skipBuf ?: ByteArray(skipBufferSize).also { skipBuf = it }
        var remaining = n
        var total = 0L
        while (remaining > 0L) {
            val chunk = minOf(buf.size.toLong(), remaining).toInt()
            val read = `in`.read(buf, 0, chunk)
            if (read <= 0) break
            digest.update(buf, 0, read)
            total += read
            remaining -= read
        }
        return total
    }

    /** Drains any unread tail so the hash always covers the full stream. */
    fun drainRemaining(buffer: ByteArray) {
        while (true) {
            val read = read(buffer, 0, buffer.size)
            if (read <= 0) break
        }
    }

    fun hexDigest(): String = bytesToHex(digest.digest())

    companion object {
        private val HEX = "0123456789abcdef".toCharArray()

        fun bytesToHex(bytes: ByteArray): String {
            val out = CharArray(bytes.size * 2)
            for (i in bytes.indices) {
                val v = bytes[i].toInt() and 0xFF
                out[i * 2] = HEX[v ushr 4]
                out[i * 2 + 1] = HEX[v and 0x0F]
            }
            return String(out)
        }
    }
}

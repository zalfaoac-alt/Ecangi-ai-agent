package org.ecangi.agent.iaaa.photos

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import kotlinx.coroutines.CancellationException

/** Owns only creation and readback of a new MediaStore item, never its source. */
internal object PhotoPublication {
    internal fun sameContent(expectedCount: Long, expected: ByteArray, readCount: Long, actual: ByteArray): Boolean =
        expectedCount == readCount && actual.contentEquals(expected)

    /** A new picture in Pictures/[album] (copies and edits); the original is never touched. */
    fun create(resolver: ContentResolver, collection: Uri, name: String, album: String, mime: String,
               active: () -> Unit, write: (java.io.OutputStream) -> Unit): Long? {
        active()
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name); put(MediaStore.Images.Media.MIME_TYPE, mime)
            if (Build.VERSION.SDK_INT >= 29) { put(MediaStore.Images.Media.RELATIVE_PATH, PhotoLibrary.albumPath(album)); put(MediaStore.Images.Media.IS_PENDING, 1) }
        }
        val destination = if (Build.VERSION.SDK_INT >= 29)
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) else collection
        val uri = resolver.insert(destination, values) ?: return null
        return try {
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            var count = 0L
            resolver.openOutputStream(uri)?.use { raw ->
                val checked = object : java.io.OutputStream() {
                    override fun write(b: Int) {
                        active(); raw.write(b); digest.update(b.toByte()); count++
                    }
                    override fun write(b: ByteArray, off: Int, len: Int) {
                        active(); raw.write(b, off, len); digest.update(b, off, len); count += len
                    }
                    override fun flush() = raw.flush()
                }
                write(checked)
                checked.flush()
            } ?: error("cannot write")
            val expected = digest.digest()
            check(count > 0)
            active()
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            check(bounds.outWidth > 0 && bounds.outHeight > 0) { "invalid image output" }
            val sample = PhotoEdit.sampleSize(bounds.outWidth, bounds.outHeight, 512L * 512)
            val decoded = resolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
            } ?: error("image data could not be decoded")
            decoded.recycle()
            active()
            if (Build.VERSION.SDK_INT >= 29) {
                check(resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null) == 1)
                check(resolver.query(uri, arrayOf(MediaStore.Images.Media.IS_PENDING), null, null, null)?.use {
                    it.moveToFirst() && it.getInt(0) == 0
                } == true)
            }
            val actual = java.security.MessageDigest.getInstance("SHA-256")
            var readCount = 0L
            resolver.openInputStream(uri)?.use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    active()
                    val n = input.read(buf)
                    if (n < 0) break
                    actual.update(buf, 0, n)
                    readCount += n
                }
            } ?: error("cannot read published image")
            check(sameContent(count, expected, readCount, actual.digest())) { "published image differs from written content" }
            active()
            ContentUris.parseId(uri)
        } catch (e: Exception) {
            // Only the new item is eligible for rollback; never delete the source.
            val cleaned = runCatching { resolver.delete(uri, null, null) == 1 }.getOrDefault(false)
            if (!cleaned) {
                if (e is CancellationException) throw CancellationException("Stopped; new image cleanup could not be confirmed").apply { initCause(e) }
                error("New image creation failed; cleanup could not be confirmed")
            }
            if (e is CancellationException) throw e
            null
        }
    }
}

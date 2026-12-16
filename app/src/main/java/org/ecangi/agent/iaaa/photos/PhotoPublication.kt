package org.ecangi.agent.iaaa.photos

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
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
            // Verify exact bytes before making the pending row visible to other apps.
            verifyBytes(resolver, uri, count, expected, active)
            active()
            if (Build.VERSION.SDK_INT >= 29) {
                check(resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null) == 1)
                check(resolver.query(uri, arrayOf(MediaStore.Images.Media.IS_PENDING), null, null, null)?.use {
                    it.moveToFirst() && it.getInt(0) == 0
                } == true)
            }
            verifyBytes(resolver, uri, count, expected, active)
            active()
            ContentUris.parseId(uri)
        } catch (e: Throwable) {
            // Only the new item is eligible for rollback; never delete the source.
            // Even a decode allocation failure must attempt cleanup, then propagate the fatal error.
            val cleaned = runCatching {
                resolver.delete(uri, null, null)
                val cursor = if (Build.VERSION.SDK_INT >= 30) resolver.query(uri, arrayOf(MediaStore.Images.Media._ID),
                    Bundle().apply {
                        putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
                        putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
                    }, null)
                else resolver.query(uri, arrayOf(MediaStore.Images.Media._ID), null, null, null)
                cursor?.use { !it.moveToFirst() } == true
            }.getOrDefault(false)
            if (!cleaned) {
                if (e is CancellationException) throw CancellationException("Stopped; new image cleanup could not be confirmed").apply { initCause(e) }
                if (e is Error) {
                    e.addSuppressed(IllegalStateException("New image cleanup could not be confirmed"))
                    throw e
                }
                throw IllegalStateException("New image creation failed; cleanup could not be confirmed", e)
            }
            if (e is CancellationException || e is Error) throw e
            null
        }
    }

    private fun verifyBytes(resolver: ContentResolver, uri: Uri, count: Long, expected: ByteArray, active: () -> Unit) {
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
        } ?: error("cannot read new image")
        check(sameContent(count, expected, readCount, actual.digest())) { "new image differs from written content" }
    }
}

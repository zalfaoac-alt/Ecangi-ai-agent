package org.ecangi.agent.iaaa.photos

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import org.ecangi.agent.iaaa.photos.PhotoLogic.Photo

/**
 * The phone's photos through Android's media store. Reading needs the photos permission; changing a photo that
 * Eagle did not create (move, trash, restore) always goes through Android's own consent dialog (PhotoConsent),
 * so the owner confirms on the system screen. New files (copies, edits) are created beside, never over, originals.
 */
class PhotoLibrary(private val context: Context) {
    companion object {
        /** Pure: where an album lives on the phone (the name was made safe by PhotoLogic.safeAlbum). */
        fun albumPath(album: String) = "Pictures/$album/"
    }
    private val resolver = context.contentResolver
    private val collection: Uri = if (Build.VERSION.SDK_INT >= 29) MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        else MediaStore.Images.Media.EXTERNAL_CONTENT_URI

    fun uri(id: Long): Uri = ContentUris.withAppendedId(collection, id)

    /** Newest first, at most [limit]; trashed ones only when asked (Android 11+). */
    fun all(limit: Int = 5000, trashed: Boolean = false): List<Photo> {
        val cols = mutableListOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME, MediaStore.Images.Media.BUCKET_DISPLAY_NAME,
            MediaStore.Images.Media.DATE_TAKEN, MediaStore.Images.Media.DATE_ADDED, MediaStore.Images.Media.SIZE,
            MediaStore.Images.Media.WIDTH, MediaStore.Images.Media.HEIGHT, MediaStore.Images.Media.MIME_TYPE)
        if (Build.VERSION.SDK_INT >= 29) cols += MediaStore.Images.Media.RELATIVE_PATH
        if (Build.VERSION.SDK_INT >= 30) cols += MediaStore.Images.Media.IS_TRASHED
        val cursor = if (Build.VERSION.SDK_INT >= 30) resolver.query(collection, cols.toTypedArray(), Bundle().apply {
            putStringArray(android.content.ContentResolver.QUERY_ARG_SORT_COLUMNS, arrayOf(MediaStore.Images.Media.DATE_ADDED))
            putInt(android.content.ContentResolver.QUERY_ARG_SORT_DIRECTION, android.content.ContentResolver.QUERY_SORT_DIRECTION_DESCENDING)
            putInt(android.content.ContentResolver.QUERY_ARG_LIMIT, limit)
            putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, if (trashed) MediaStore.MATCH_ONLY else MediaStore.MATCH_EXCLUDE)
        }, null) else resolver.query(collection, cols.toTypedArray(), null, null, "${MediaStore.Images.Media.DATE_ADDED} DESC")
        val out = mutableListOf<Photo>()
        cursor?.use { c ->
            fun s(n: String) = c.getColumnIndex(n).takeIf { it >= 0 }?.let { c.getString(it) }.orEmpty()
            fun l(n: String) = c.getColumnIndex(n).takeIf { it >= 0 }?.let { c.getLong(it) } ?: 0L
            while (c.moveToNext() && out.size < limit) {
                val taken = l(MediaStore.Images.Media.DATE_TAKEN).takeIf { it > 0 } ?: (l(MediaStore.Images.Media.DATE_ADDED) * 1000)
                out += Photo(l(MediaStore.Images.Media._ID), s(MediaStore.Images.Media.DISPLAY_NAME), s(MediaStore.Images.Media.BUCKET_DISPLAY_NAME),
                    s("relative_path"), taken, l(MediaStore.Images.Media.SIZE), l(MediaStore.Images.Media.WIDTH).toInt(),
                    l(MediaStore.Images.Media.HEIGHT).toInt(), s(MediaStore.Images.Media.MIME_TYPE), l("is_trashed") == 1L)
            }
        }
        return out
    }

    /** SHA-256 read in small pieces (a 20 MB photo never sits whole in memory). */
    fun sha256(id: Long): String? = runCatching {
        val md = java.security.MessageDigest.getInstance("SHA-256"); val buf = ByteArray(64 * 1024)
        resolver.openInputStream(uri(id))?.use { s -> while (true) { val n = s.read(buf); if (n < 0) break; md.update(buf, 0, n) } } ?: return null
        md.digest().joinToString("") { "%02x".format(it) }
    }.getOrNull()

    fun bytes(id: Long): ByteArray? = runCatching { resolver.openInputStream(uri(id))?.use { it.readBytes() } }.getOrNull()

    /** A small grey 9×8 version for the look-alike hash (decoded at low resolution: fast, little memory). */
    fun grey9x8(id: Long): IntArray? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri(id))?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1; while (bounds.outWidth / (sample * 2) >= 64 && bounds.outHeight / (sample * 2) >= 64) sample *= 2
        val small = resolver.openInputStream(uri(id))?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) } ?: return null
        val tiny = Bitmap.createScaledBitmap(small, 9, 8, true)
        IntArray(72) { i -> val c = tiny.getPixel(i % 9, i / 9); (((c shr 16) and 255) * 299 + ((c shr 8) and 255) * 587 + (c and 255) * 114) / 1000 }
            .also { if (tiny !== small) tiny.recycle(); small.recycle() }
    }.getOrNull()

    /** A new picture in Pictures/[album] (copies and edits); the original is never touched. */
    fun create(name: String, album: String, mime: String, write: (java.io.OutputStream) -> Unit): Long? {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name); put(MediaStore.Images.Media.MIME_TYPE, mime)
            if (Build.VERSION.SDK_INT >= 29) { put(MediaStore.Images.Media.RELATIVE_PATH, albumPath(album)); put(MediaStore.Images.Media.IS_PENDING, 1) }
        }
        val uri = resolver.insert(collection, values) ?: return null
        return try {
            resolver.openOutputStream(uri)?.use(write) ?: error("cannot write")
            if (Build.VERSION.SDK_INT >= 29) resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
            ContentUris.parseId(uri)
        } catch (e: Exception) { resolver.delete(uri, null, null); null }   // only the half-written new file
    }

    /** Moves photos into Pictures/[album] after the owner allowed it on Android's own dialog (Android 11+). */
    suspend fun move(ids: List<Long>, album: String): Int {
        if (Build.VERSION.SDK_INT < 30) return -1
        val uris = ids.map(::uri)
        if (!PhotoConsent.ask(context, MediaStore.createWriteRequest(resolver, uris).intentSender)) return 0
        return uris.count { u -> runCatching { resolver.update(u, ContentValues().apply { put(MediaStore.Images.Media.RELATIVE_PATH, albumPath(album)) }, null, null) > 0 }.getOrDefault(false) }
    }

    /** To the trash (Android keeps it ~30 days) or back, only after the owner confirms on Android's dialog. */
    suspend fun trash(ids: List<Long>, toTrash: Boolean): Boolean {
        if (Build.VERSION.SDK_INT < 30) return false
        val ok = PhotoConsent.ask(context, MediaStore.createTrashRequest(resolver, ids.map(::uri), toTrash).intentSender)
        // Android does the change itself when he allows it: report what is really true on the phone, not only the answer.
        return ok || all(20_000, trashed = toTrash).map { it.id }.toSet().containsAll(ids)
    }
}

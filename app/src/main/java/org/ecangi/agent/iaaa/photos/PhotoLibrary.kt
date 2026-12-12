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
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CancellationException
import org.ecangi.agent.iaaa.screen.ScreenPolicy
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

    /** Do not buffer unbounded private media before showing the owner an upload prompt. */
    internal suspend fun bytesForVision(id: Long): ByteArray? = try {
        resolver.openInputStream(uri(id))?.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(32 * 1024)
            while (true) {
                currentCoroutineContext().ensureActive()
                if (ScreenPolicy.stopped.get()) throw CancellationException("Stopped by the owner")
                val n = input.read(buf)
                if (n < 0) break
                if (out.size() + n > 16 * 1024 * 1024) return null
                out.write(buf, 0, n)
            }
            out.toByteArray()
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: java.io.IOException) {
        null
    } catch (_: SecurityException) {
        null
    }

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

    /** Read one concrete item and bind metadata to its MediaStore identity and database version. */
    @androidx.annotation.RequiresApi(30)
    internal fun moveLocation(u: Uri): PhotoMoveReceipt.Location? = runCatching {
        val volume = u.pathSegments.firstOrNull() ?: return null
        val version = MediaStore.getVersion(context, volume) ?: return null
        val columns = arrayOf(MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.GENERATION_ADDED, MediaStore.MediaColumns.GENERATION_MODIFIED)
        val row = resolver.query(u, columns, null, null, null)?.use { c ->
            if (!c.moveToFirst() || (0..3).any(c::isNull)) null
            else PhotoMoveReceipt.Location(c.getString(0), c.getLong(1), c.getLong(2), c.getLong(3), version)
                .takeIf { it.valid() && !c.moveToNext() }
        } ?: return null
        resolver.openFileDescriptor(u, "r")?.use { fd ->
            row.takeIf { fd.statSize == row.bytes && MediaStore.getVersion(context, volume) == version }
        }
    }.getOrNull()

    /** A merged/external query identifies the concrete writable volume; ambiguous IDs never dispatch. */
    private fun moveUri(id: Long): Uri? = runCatching {
        resolver.query(uri(id), arrayOf(MediaStore.Images.Media.VOLUME_NAME), null, null, null)?.use { c ->
            if (!c.moveToFirst()) return@use null
            val volume = c.getString(0)
            if (volume.isNullOrBlank() || volume == MediaStore.VOLUME_EXTERNAL || c.moveToNext()) return@use null
            ContentUris.withAppendedId(MediaStore.Images.Media.getContentUri(volume), id)
        }
    }.getOrNull()

    /** Destination is reported only after per-item readback; existing Android consent remains authoritative. */
    internal suspend fun move(ids: List<Long>, album: String): PhotoMoveReceipt.Batch? {
        if (Build.VERSION.SDK_INT < 30) return null
        val ctx = currentCoroutineContext()
        fun requireActive() {
            ctx.ensureActive()
            if (ScreenPolicy.stopped.get()) throw CancellationException("Stopped by owner")
        }
        val uris = ids.map { requireActive(); moveUri(it) }
        val destination = albumPath(album)
        val before = uris.filterNotNull().associateWith { requireActive(); moveLocation(it) }
        val changing = before.keys.filter { before[it]?.relativePath?.let { path -> path != destination } == true }
        requireActive()
        if (changing.isNotEmpty() && !PhotoConsent.ask(context,
                MediaStore.createWriteRequest(resolver, changing).intentSender)) return null
        val results = uris.map { u ->
            requireActive()
            if (u == null) return@map PhotoMoveReceipt.Item.UNCONFIRMED
            val initial = before[u] ?: return@map PhotoMoveReceipt.Item.UNCONFIRMED
            // A result obtained while the dialog was open may no longer identify the same original.
            if (moveLocation(u) != initial) return@map PhotoMoveReceipt.Item.UNCONFIRMED
            requireActive()
            val changed = initial.relativePath != destination && runCatching {
                resolver.update(u, ContentValues().apply { put(MediaStore.Images.Media.RELATIVE_PATH, destination) },
                    null, null) == 1
            }.getOrDefault(false)
            PhotoMoveReceipt.classify(initial, moveLocation(u), destination, changed)
        }
        return PhotoMoveReceipt.batch(results)
    }

    @androidx.annotation.RequiresApi(30)
    private fun trashSnapshot(id: Long): PhotoTrashReceipt.Snapshot? = runCatching {
        val columns = arrayOf(MediaStore.MediaColumns.VOLUME_NAME, MediaStore.MediaColumns.GENERATION_ADDED, MediaStore.MediaColumns.IS_TRASHED)
        val query = Bundle().apply { putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE) }
        resolver.query(uri(id), columns, query, null)?.use { cursor ->
            if (!cursor.moveToFirst() || (0..2).any(cursor::isNull)) return@use null
            val volume = cursor.getString(0)
            val generation = cursor.getLong(1)
            val flag = cursor.getInt(2)
            if (volume.isNullOrBlank() || volume == MediaStore.VOLUME_EXTERNAL ||
                generation <= 0 || flag !in 0..1 || cursor.moveToNext()) return@use null
            val target = ContentUris.withAppendedId(MediaStore.Images.Media.getContentUri(volume), id)
            PhotoTrashReceipt.Snapshot(target.toString(), generation, flag == 1)
        }
    }.getOrNull()

    /** Android applies trash/restore itself; verify the same concrete item afterwards, not the dialog result. */
    internal suspend fun trash(ids: List<Long>, toTrash: Boolean): PhotoTrashReceipt.Batch? {
        if (Build.VERSION.SDK_INT < 30) return null
        val ctx = currentCoroutineContext()
        return PhotoTrashReceipt.apply(ids, toTrash, ::trashSnapshot, { targets ->
            PhotoConsent.ask(context, MediaStore.createTrashRequest(resolver, targets.map(Uri::parse), toTrash).intentSender)
        }, {
            ctx.ensureActive()
            if (ScreenPolicy.stopped.get()) throw CancellationException("Stopped by the owner")
        })
    }
}

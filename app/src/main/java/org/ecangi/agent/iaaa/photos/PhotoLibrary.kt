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

        internal fun classifyTrash(before: Boolean?, after: Boolean?, desired: Boolean): TrashStatus = when {
            before == null || after == null -> TrashStatus.UNCONFIRMED
            after == desired -> TrashStatus.VERIFIED
            after == before -> TrashStatus.UNCHANGED
            else -> TrashStatus.UNCONFIRMED
        }

        internal fun classifyAccess(sdk: Int, full: Boolean, selected: Boolean): Access = when {
            full -> Access.FULL
            sdk >= 34 && selected -> Access.SELECTED
            sdk >= 29 -> Access.OWNED_ONLY
            else -> Access.DENIED
        }

        internal fun transfer(input: java.io.InputStream, out: java.io.OutputStream, active: () -> Unit) {
            val buffer = ByteArray(64 * 1024)
            while (true) {
                active()
                val count = input.read(buffer)
                if (count < 0) break
                out.write(buffer, 0, count)
            }
            active()
        }
    }
    private val resolver = context.contentResolver
    private val collection: Uri = if (Build.VERSION.SDK_INT >= 29) MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        else MediaStore.Images.Media.EXTERNAL_CONTENT_URI

    fun uri(id: Long): Uri = ContentUris.withAppendedId(collection, id)

    enum class Access { FULL, SELECTED, OWNED_ONLY, DENIED }

    internal fun access(): Access {
        fun granted(permission: String) =
            context.checkSelfPermission(permission) == android.content.pm.PackageManager.PERMISSION_GRANTED
        return classifyAccess(Build.VERSION.SDK_INT,
            granted(if (Build.VERSION.SDK_INT >= 33) "android.permission.READ_MEDIA_IMAGES" else "android.permission.READ_EXTERNAL_STORAGE"),
            Build.VERSION.SDK_INT >= 34 && granted("android.permission.READ_MEDIA_VISUAL_USER_SELECTED"))
    }

    /** Newest first. Null limit enumerates all accessible rows; never applies a hidden provider limit. */
    fun all(limit: Int? = null, trashed: Boolean = false, active: () -> Unit = {}): List<Photo> {
        require(limit == null || limit > 0)
        active()
        if (access() == Access.DENIED) throw SecurityException("Photo library permission denied")
        val cols = mutableListOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME, MediaStore.Images.Media.BUCKET_DISPLAY_NAME,
            MediaStore.Images.Media.DATE_TAKEN, MediaStore.Images.Media.DATE_ADDED, MediaStore.Images.Media.SIZE,
            MediaStore.Images.Media.WIDTH, MediaStore.Images.Media.HEIGHT, MediaStore.Images.Media.MIME_TYPE)
        if (Build.VERSION.SDK_INT >= 29) cols += MediaStore.Images.Media.RELATIVE_PATH
        if (Build.VERSION.SDK_INT >= 30) cols += MediaStore.Images.Media.IS_TRASHED
        val cursor = if (Build.VERSION.SDK_INT >= 30) resolver.query(collection, cols.toTypedArray(), Bundle().apply {
            putStringArray(android.content.ContentResolver.QUERY_ARG_SORT_COLUMNS, arrayOf(MediaStore.Images.Media.DATE_ADDED, MediaStore.Images.Media._ID))
            putInt(android.content.ContentResolver.QUERY_ARG_SORT_DIRECTION, android.content.ContentResolver.QUERY_SORT_DIRECTION_DESCENDING)
            // Limit output locally so providers that ignore query arguments behave identically.
            putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, if (trashed) MediaStore.MATCH_ONLY else MediaStore.MATCH_EXCLUDE)
        }, null) else resolver.query(collection, cols.toTypedArray(), null, null, "${MediaStore.Images.Media.DATE_ADDED} DESC, ${MediaStore.Images.Media._ID} DESC")
        val out = mutableListOf<Photo>()
        checkNotNull(cursor) { "MediaStore returned no cursor" }.use { c ->
            fun s(n: String) = c.getColumnIndex(n).takeIf { it >= 0 }?.let { c.getString(it) }.orEmpty()
            fun l(n: String) = c.getColumnIndex(n).takeIf { it >= 0 }?.let { c.getLong(it) } ?: 0L
            while ((limit == null || out.size < limit) && c.moveToNext()) {
                active()
                val taken = l(MediaStore.Images.Media.DATE_TAKEN).takeIf { it > 0 } ?: (l(MediaStore.Images.Media.DATE_ADDED) * 1000)
                out += Photo(l(MediaStore.Images.Media._ID), s(MediaStore.Images.Media.DISPLAY_NAME), s(MediaStore.Images.Media.BUCKET_DISPLAY_NAME),
                    s("relative_path"), taken, l(MediaStore.Images.Media.SIZE), l(MediaStore.Images.Media.WIDTH).toInt(),
                    l(MediaStore.Images.Media.HEIGHT).toInt(), s(MediaStore.Images.Media.MIME_TYPE), l("is_trashed") == 1L)
            }
        }
        return out
    }

    /** SHA-256 read in small pieces (a 20 MB photo never sits whole in memory). */
    fun sha256(id: Long, active: () -> Unit = {}): String? {
        return try {
            val md = java.security.MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(64 * 1024)
            resolver.openInputStream(uri(id))?.use { input ->
                while (true) {
                    active()
                    val n = input.read(buf)
                    if (n < 0) break
                    md.update(buf, 0, n)
                }
            } ?: return null
            active()
            md.digest().joinToString("") { "%02x".format(it) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    internal fun open(id: Long): java.io.InputStream =
        resolver.openInputStream(uri(id)) ?: error("cannot read photo")

    internal fun copyTo(id: Long, out: java.io.OutputStream, active: () -> Unit) {
        open(id).use { input -> transfer(input, out, active) }
    }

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
    fun grey9x8(id: Long, active: () -> Unit = {}): IntArray? {
        return try {
            active()
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            open(id).use { BitmapFactory.decodeStream(it, null, bounds) }
            val sample = PhotoEdit.sampleSize(bounds.outWidth, bounds.outHeight, 64L * 64)
            active()
            val orientation = PhotoEdit.orientation({ open(id) }, bounds.outMimeType)
            active()
            val small = open(id).use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
                ?: return null
            var oriented = small
            var tiny: Bitmap? = null
            try {
                active()
                oriented = PhotoEdit.orient(small, orientation)
                active()
                val scaled = Bitmap.createScaledBitmap(oriented, 9, 8, true)
                tiny = scaled
                IntArray(72) { i ->
                    val c = scaled.getPixel(i % 9, i / 9)
                    (((c shr 16) and 255) * 299 + ((c shr 8) and 255) * 587 + (c and 255) * 114) / 1000
                }
            } finally {
                tiny?.takeIf { it !== oriented }?.recycle()
                if (oriented !== small) oriented.recycle()
                small.recycle()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    /** A new picture in Pictures/[album] (copies and edits); the original is never touched. */
    fun create(name: String, album: String, mime: String, active: () -> Unit = {},
               write: (java.io.OutputStream) -> Unit): Long? =
        PhotoPublication.create(resolver, collection, name, album, mime, active, write)

    /** Bind a concrete readable MediaStore row to its identity and database version. */
    internal fun moveLocation(u: Uri): PhotoMoveReceipt.Location? = runCatching {
        val volume = u.pathSegments.firstOrNull() ?: return null
        val version = MediaStore.getVersion(context, volume) ?: return null
        val columns = arrayOf(MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.GENERATION_ADDED, MediaStore.MediaColumns.GENERATION_MODIFIED)
        val row = resolver.query(u, columns, null, null, null)?.use { c ->
            if (!c.moveToFirst() || columns.indices.any(c::isNull)) null
            else PhotoMoveReceipt.Location(c.getString(0), c.getLong(1), c.getLong(2),
                c.getLong(columns.lastIndex), version)
                .takeIf { it.valid() && !c.moveToNext() }
        } ?: return null
        resolver.openFileDescriptor(u, "r")?.use { fd ->
            row.takeIf { fd.statSize == row.bytes && MediaStore.getVersion(context, volume) == version }
        }
    }.getOrNull()

    /** A merged/external query identifies the concrete writable volume; ambiguous IDs never dispatch. */
    private fun moveUri(id: Long, includeTrash: Boolean = false): Uri? = runCatching {
        val args = Bundle().apply {
            if (includeTrash) putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
        }
        resolver.query(uri(id), arrayOf(MediaStore.Images.Media.VOLUME_NAME), args, null)?.use { c ->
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

    enum class TrashStatus { VERIFIED, UNCHANGED, UNCONFIRMED }
    data class TrashItem(val id: Long, val status: TrashStatus)
    data class TrashReceipt(val approved: Boolean, val items: List<TrashItem>)

    /** Android performs the change; approval alone is never a success receipt. */
    suspend fun trash(ids: List<Long>, toTrash: Boolean): TrashReceipt {
        if (Build.VERSION.SDK_INT < 30) return TrashReceipt(false, ids.map { TrashItem(it, TrashStatus.UNCONFIRMED) })
        val ctx = currentCoroutineContext()
        fun active() {
            ctx.ensureActive()
            if (ScreenPolicy.stopped.get()) throw CancellationException("Stopped by owner")
        }
        val uris = ids.map { active(); moveUri(it, includeTrash = true) }
        val before = uris.map { uri -> active(); uri?.let { PhotoTrashReadback.snapshot(context, resolver, it) } }
        // A mixed or changed selection must not dispatch a subset.
        if (uris.any { it == null } || before.any { it == null || it.trashed == toTrash })
            return TrashReceipt(false, ids.map { TrashItem(it, TrashStatus.UNCONFIRMED) })
        active()
        val approved = PhotoConsent.ask(context, MediaStore.createTrashRequest(resolver, uris.filterNotNull(), toTrash).intentSender)
        // The system may have changed a subset even when consent returned false. Read every exact URI.
        val items = ids.mapIndexed { i, id ->
            active()
            val after = uris[i]?.let { PhotoTrashReadback.snapshot(context, resolver, it) }
            TrashItem(id, TrashStatus.valueOf(PhotoTrashReadback.classify(before[i], after, toTrash).name))
        }
        return TrashReceipt(approved, items)
    }
}

package org.ecangi.agent.media

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

/** A byte-identical group. No destructive operations are exposed. */
data class DuplicateImage(
    val uri: Uri,
    val bytes: Long,
    val displayName: String
)
data class DuplicateGroup(val sha256: String, val images: List<DuplicateImage>) {
    val redundantBytes: Long get() = images.drop(1).sumOf { it.bytes }
}
data class DuplicateReport(
    val indexed: Int,
    val hashed: Int,
    val unreadable: Int,
    val groups: List<DuplicateGroup>
) {
    val duplicateFiles: Int get() = groups.sumOf { it.images.size - 1 }
    val redundantBytes: Long get() = groups.sumOf { it.redundantBytes }
}

/**
 * Real MediaStore query + streaming SHA-256. Query only visible media.
 * 64 KiB working buffer; never decodes images; no delete API.
 * A stable snapshot is NOT guaranteed while external apps edit the library.
 */
class MediaDuplicateEngine(private val context: Context) {
    suspend fun scan(onProgress: (processed: Int, total: Int) -> Unit = { _, _ -> }): DuplicateReport =
        withContext(Dispatchers.IO) {
            val base = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            val projection = arrayOf(
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.SIZE,
                MediaStore.Images.Media.DISPLAY_NAME
            )
            val candidates = ArrayList<DuplicateImage>()
            context.contentResolver.query(base, projection, null, null,
                "${MediaStore.Images.Media._ID} ASC")?.use { cursor ->
                val id = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                val size = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.SIZE)
                val name = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
                while (cursor.moveToNext()) {
                    coroutineContext.ensureActive()
                    val bytes = cursor.getLong(size)
                    if (bytes >= 0) candidates += DuplicateImage(
                        ContentUris.withAppendedId(base, cursor.getLong(id)),
                        bytes,
                        cursor.getString(name).orEmpty()
                    )
                }
            } ?: error("MediaStore query failed; verify image permission")
            // Files with unique byte lengths cannot be exact duplicates.
            val bySize = candidates.groupBy { it.bytes }
            val sameSize = bySize.values.filter { it.size > 1 }.flatten()
            val hashed = linkedMapOf<Pair<Long, String>, MutableList<DuplicateImage>>()
            var unreadable = 0
            sameSize.forEachIndexed { index, item ->
                coroutineContext.ensureActive()
                try {
                    val digest = MessageDigest.getInstance("SHA-256")
                    context.contentResolver.openInputStream(item.uri)?.use { stream ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            coroutineContext.ensureActive()
                            val count = stream.read(buffer)
                            if (count < 0) break
                            if (count > 0) digest.update(buffer, 0, count)
                        }
                    } ?: error("Cannot read media")
                    val hex = digest.digest().joinToString("") { "%02x".format(it) }
                    hashed.getOrPut(item.bytes to hex) { mutableListOf() }.add(item)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    unreadable++
                }
                onProgress(index + 1, sameSize.size)
            }
            DuplicateReport(candidates.size, sameSize.size, unreadable,
                hashed.filterValues { it.size > 1 }.map { (key, files) ->
                    DuplicateGroup(key.second, files.toList())
                }.sortedByDescending { it.redundantBytes })
        }
}

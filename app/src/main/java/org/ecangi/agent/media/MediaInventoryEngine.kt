package org.ecangi.agent.media

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.json.JSONArray
import org.json.JSONObject

data class MediaInventoryItem(val uri: Uri, val name: String, val bytes: Long,
                              val mime: String, val kind: String)

/** Inspect only the media files Android actually exposes to this application. */
class MediaInventoryEngine(private val context: Context) {
    suspend fun largeMedia(max: Int = 100): List<MediaInventoryItem> =
        withContext(Dispatchers.IO) {
            require(max in 1..300)
            val output = mutableListOf<MediaInventoryItem>()
            val resolver = context.contentResolver
            val collections = listOf(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI to "image",
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI to "video"
            )
            for ((uri, kind) in collections) {
                try {
                    val columns = arrayOf(MediaStore.MediaColumns._ID,
                        MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE,
                        MediaStore.MediaColumns.MIME_TYPE)
                    resolver.query(uri, columns, null, null,
                        MediaStore.MediaColumns.SIZE + " DESC")?.use { cursor ->
                        val id = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                        val name = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                        val size = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                        val mime = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
                        var scanned = 0
                        while (cursor.moveToNext() && scanned++ < 1200) {
                            val bytes = cursor.getLong(size)
                            if (bytes <= 0) continue
                            output.add(MediaInventoryItem(
                                ContentUris.withAppendedId(uri, cursor.getLong(id)),
                                cursor.getString(name).orEmpty().take(200), bytes,
                                cursor.getString(mime).orEmpty(), kind))
                        }
                    }
                } catch (e: CancellationException) { throw e }
                catch (e: SecurityException) { /* Other media type not granted. */ }
            }
            output.sortedByDescending { it.bytes }.take(max)
        }
}

class InspectMediaStorageTool(private val context: Context) : NativeTool {
    override val definition = ToolDefinition(
        "inspect_media_storage",
        "Inspect largest Android-accessible photos/videos by byte size. " +
            "Returns exact content URIs, MIME, bytes; size alone cannot prove a duplicate. " +
            "To delete or trash multiple entries, Android system permission is required.",
        JSONObject("""{"type":"object","properties":{"max_items":{"type":"integer","minimum":1,"maximum":100}},"required":[],"additionalProperties":false}""")
    )
    override suspend fun execute(arguments: JSONObject): String {
        require(arguments.length() <= 1)
        val max = arguments.optInt("max_items", 40)
        require(max in 1..100)
        val files = MediaInventoryEngine(context).largeMedia(max)
        val rows = JSONArray()
        files.forEach {
            rows.put(JSONObject().put("uri", it.uri.toString()).put("name", it.name)
                .put("bytes", it.bytes).put("mime", it.mime).put("kind", it.kind))
        }
        return JSONObject().put("status", "VISIBLE_MEDIA_ONLY")
            .put("sampleSize", files.size).put("items", rows)
            .put("note", "Read only. Android media permissions can limit visibility. " +
                "Large files are not necessarily unnecessary.")
            .toString()
    }
}

package org.ecangi.agent.cleanv2

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Taking a picture with the phone's camera app. The camera writes one file into Eagle's cache folder (shared with it
 * for that single capture); afterwards the photo is moved into the owner's documents folder, the same place every
 * attachment lives, and the cache copy is gone. No camera permission is needed because Eagle never opens the camera
 * itself.
 */
object CameraCapture {
    const val MAX_BYTES = 20L * 1024 * 1024
    private const val CAMERA_DIR = "camera"
    private val STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")

    /** Pure: "photo-20261223-013045.jpg" for [at] in [zone]. */
    fun fileName(at: Instant, zone: ZoneId): String = "photo-" + STAMP.format(at.atZone(zone)) + ".jpg"

    /** Pure: [name], or "photo-...-2.jpg" and so on, until [taken] says the name is free. */
    fun uniqueName(name: String, taken: (String) -> Boolean): String {
        if (!taken(name)) return name
        val stem = name.substringBeforeLast('.')
        val extension = name.substringAfterLast('.', "")
        return generateSequence(2) { it + 1 }.map { "$stem-$it.$extension" }.first { !taken(it) }
    }

    /** Pure: a capture is usable when the camera wrote something and it is not larger than any other attachment. */
    fun usable(size: Long): Boolean = size in 1..MAX_BYTES

    /** The empty file the camera app writes into, and the address it is given. */
    fun newTarget(context: Context): Pair<File, Uri> {
        val dir = File(context.cacheDir, CAMERA_DIR).apply { mkdirs() }
        val file = File(dir, fileName(Instant.now(), ZoneId.systemDefault()))
        return file to FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    }

    /** Moves a finished capture into the documents folder; null when it is empty, too large or cannot be moved. */
    fun adopt(context: Context, capture: File): String? {
        val docs = File(context.filesDir, "documents").apply { mkdirs() }
        if (!capture.isFile || !usable(capture.length())) {
            capture.delete()
            return null
        }
        val name = uniqueName(capture.name) { File(docs, it).exists() }
        val moved = runCatching { capture.copyTo(File(docs, name), overwrite = false) }.isSuccess
        capture.delete()
        return name.takeIf { moved }
    }

    fun failureText(language: String): String = when (language) {
        "ar" -> "تعذّر التقاط الصورة. حاول مرة أخرى."
        "fr" -> "Impossible de prendre la photo. Réessayez."
        else -> "The photo could not be taken. Please try again."
    }
}

package org.ecangi.agent.cleanv2

import android.content.ActivityNotFoundException
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.StorageRecovery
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
        val moved = runCatching {
            StorageRecovery.land(File(docs, name)) { capture.copyTo(it, overwrite = true) }
        }.isSuccess
        if (moved) capture.delete()   // a photo that could not be moved (a full phone) stays in the camera folder
        return name.takeIf { moved }
    }

    fun failureText(language: String): String = when (language) {
        "ar" -> "تعذّر التقاط الصورة. حاول مرة أخرى."
        "fr" -> "Impossible de prendre la photo. Réessayez."
        else -> "The photo could not be taken. Please try again."
    }
}

/**
 * Returns the function that opens the camera app. The finished photo arrives through [onPhoto] as an attachment name;
 * a failure arrives through [onError] in the owner's language. [allowed] is false in a temporary chat.
 */
@Composable
fun rememberCameraStarter(allowed: () -> Boolean, onPhoto: (String) -> Unit, onError: (String) -> Unit): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var path by rememberSaveable { mutableStateOf<String?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        val capture = path?.let(::File)
        path = null
        if (capture != null) scope.launch {
            val name = withContext(Dispatchers.IO) {
                if (taken) CameraCapture.adopt(context, capture) else null.also { capture.delete() }
            }
            if (name != null) onPhoto(name)
            else if (taken) onError(CameraCapture.failureText(AppLanguage.current(context)))
        }
    }
    return start@{
        if (!allowed()) {
            onError(TemporaryChat.ATTACHMENTS_UNAVAILABLE)
            return@start
        }
        val (file, uri) = CameraCapture.newTarget(context)
        path = file.path
        try {
            launcher.launch(uri)
        } catch (_: ActivityNotFoundException) {
            path = null
            onError(CameraCapture.failureText(AppLanguage.current(context)))
        }
    }
}

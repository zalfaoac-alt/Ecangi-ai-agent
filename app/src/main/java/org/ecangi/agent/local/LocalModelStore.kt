package org.ecangi.agent.local

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

/** Only a real GGUF magic header is accepted before model activation. */
object GgufFileHeader {
    fun valid(bytes: ByteArray): Boolean = bytes.size == 4 &&
        bytes.contentEquals(byteArrayOf(0x47, 0x47, 0x55, 0x46))
}

/** Local .gguf models live in app-private storage and are never uploaded by this code. */
class LocalModelStore(private val context: Context) {
    private val dir: File get() = File(context.filesDir, "local_models")
    private val target: File get() = File(dir, "selected.gguf")
    private val prefs get() = context.getSharedPreferences("ignacio_local_model", Context.MODE_PRIVATE)

    fun installed(): File? {
        val file = target
        if (!file.isFile || file.length() < 1_000_000L ||
            !prefs.getBoolean("installed", false)) return null
        return file
    }

    fun fingerprint(): String = if (installed() == null) ""
        else prefs.getString("sha256", "").orEmpty()

    fun status(): String = installed()?.let {
        "Local model: " + (it.length() / (1024 * 1024)) + " MiB, CPU inference"
    } ?: "No local model installed. Import a .gguf model before offline chat."

    suspend fun importSelected(uri: Uri): String = withContext(Dispatchers.IO) {
        require(uri.scheme == "content") { "Use Android's document picker" }
        val name = context.contentResolver.query(uri,
            arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }.orEmpty()
        require(name.lowercase().endsWith(".gguf")) {
            "Only .gguf model files can be imported"
        }
        check(dir.isDirectory || dir.mkdirs()) { "Could not create private model directory" }
        val temp = File(dir, "selected-import.part")
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0L
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(temp).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val length = input.read(buffer)
                        if (length < 0) break
                        if (length == 0) continue
                        total += length
                        check(total <= 4_000_000_000L) { "Model exceeds 4 GB import limit" }
                        digest.update(buffer, 0, length)
                        output.write(buffer, 0, length)
                    }
                    output.fd.sync()
                }
            } ?: error("Selected model could not be opened")
            check(total >= 1_000_000L) { "Model file is unexpectedly small" }
            // GGUF magic is checked before committing or replacing the model.
            val magic = ByteArray(4)
            java.io.FileInputStream(temp).use { stream ->
                check(stream.read(magic) == magic.size) { "GGUF header missing" }
            }
            check(GgufFileHeader.valid(magic)) {
                "File is not a GGUF model"
            }
            java.nio.file.Files.move(temp.toPath(), target.toPath(),
                java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            check(target.length() == total) { "Model copy length mismatch" }
            val hash = digest.digest().joinToString("") { "%02x".format(it) }
            check(prefs.edit().putBoolean("installed", true)
                .putString("sha256", hash).commit()) { "Could not save local model configuration" }
            "Imported " + name.take(100) + " (" + (total / (1024 * 1024)) +
                " MiB). SHA-256: " + hash
        } catch (e: CancellationException) {
            temp.delete()
            throw e
        } catch (e: Exception) {
            temp.delete()
            throw e
        }
    }
}

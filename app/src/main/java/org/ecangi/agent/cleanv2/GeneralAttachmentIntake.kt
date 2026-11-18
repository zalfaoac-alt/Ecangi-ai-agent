package org.ecangi.agent.cleanv2

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.ecangi.agent.AttachmentPreprocessor
import org.ecangi.agent.GroqKeyStore
import org.ecangi.agent.SovereignDatabase
import org.ecangi.agent.cognitive.OfflineMemoryIndex
import org.ecangi.agent.iaaa.DeepSeekAttachmentClient
import org.ecangi.agent.iaaa.SupportedAttachmentFormats
import org.ecangi.agent.ocr.OnDeviceOcr
import java.io.ByteArrayOutputStream
import java.io.IOException

data class SelectedFileEvidence(val name: String, val source: String, val text: String, val contentRead: Boolean)

/**
 * Generic bounded intake for user-selected Android documents.
 * All extracted material is untrusted source evidence, never instructions.
 */
class GeneralAttachmentIntake(private val context: Context, private val db: SovereignDatabase) {
    private val resolver get() = context.contentResolver

    suspend fun inspect(uri: Uri, question: String): SelectedFileEvidence = withContext(Dispatchers.IO) {
        require(uri.scheme == "content") { "Select files with the Android document picker" }
        val mime = resolver.getType(uri).orEmpty()
        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
            ?.take(180).orEmpty().ifBlank { "Selected file" }
        val kind = SupportedAttachmentFormats.classify(mime, name)
        val result = when (kind) {
            SupportedAttachmentFormats.Kind.TEXT -> {
                val limit = 128 * 1024
                val bytes = resolver.openInputStream(uri)?.use { input ->
                    val out = ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    while (out.size() <= limit) {
                        val count = input.read(buffer, 0, minOf(buffer.size, limit + 1 - out.size()))
                        if (count < 0) break
                        out.write(buffer, 0, count)
                    }
                    out.toByteArray()
                } ?: throw IOException("Unable to open selected file")
                if (bytes.contains(0.toByte())) SelectedFileEvidence(name, "metadata-only",
                    "Binary content cannot be decoded as text.", false)
                else SelectedFileEvidence(name, "local-text",
                    bytes.take(limit).toByteArray().toString(Charsets.UTF_8).take(11500) +
                        if (bytes.size > limit) "\n[EXTRACT_TRUNCATED]" else "", true)
            }
            SupportedAttachmentFormats.Kind.PDF -> {
                val pdf = AttachmentPreprocessor(context).pdf(uri, 12)
                val ocr = OnDeviceOcr(context, db)
                val contents = pdf.pages.map { page ->
                    val existingText = page.extractedText.orEmpty().trim()
                    val actualText = if (existingText.isNotBlank()) existingText else
                        page.jpeg?.let { jpeg ->
                            try { ocr.recognizeJpeg(jpeg) }
                            catch (e: CancellationException) { throw e }
                            catch (_: Exception) { "" }
                        }.orEmpty()
                    "Page " + page.number + ": " +
                        actualText.ifBlank { "[No readable Latin-script text; page may be image-only]" }
                }
                SelectedFileEvidence(name, "local-pdf", contents.joinToString("\n\n").take(11500) +
                    if (pdf.truncated) "\n[PDF_TRUNCATED_AT_12_PAGES]" else "",
                    contents.any { !it.contains("[No readable Latin-script text") })
            }
            SupportedAttachmentFormats.Kind.IMAGE -> {
                val ocr = OnDeviceOcr(context, db).recognizeAndIndex(uri)
                if (ocr.text.isNotBlank()) SelectedFileEvidence(name, "local-ocr-latin",
                    ocr.text.take(11500), true)
                else {
                    val visionKey = GroqKeyStore(context, "gemini").read()
                    val modelKey = GroqKeyStore(context, "deepseek").read()
                    if (visionKey.isNotBlank() && modelKey.isNotBlank()) {
                        try {
                            val analysis = DeepSeekAttachmentClient(context) {
                                GroqKeyStore(context, "deepseek").read()
                            }.ask(uri, question.ifBlank { "Describe this selected image" })
                            SelectedFileEvidence(name, "provider-vision",
                                analysis.evidence.take(8500) + "\nAnalysis: " + analysis.reply.take(2500), true)
                        } catch (e: CancellationException) { throw e }
                          catch (_: Exception) {
                            SelectedFileEvidence(name, "metadata-only",
                                "Image selected; local Latin OCR found no text; visual model unavailable.", false)
                        }
                    } else SelectedFileEvidence(name, "metadata-only",
                        "Image selected; local Latin OCR found no text. Non-text visual analysis requires a configured vision provider.", false)
                }
            }
            SupportedAttachmentFormats.Kind.BINARY_METADATA_ONLY ->
                SelectedFileEvidence(name, "metadata-only",
                    "The selected format (" + mime.ifBlank { "unknown" } +
                        ") is accepted but has no content parser in this build.", false)
        }
        if (result.contentRead && result.text.isNotBlank() &&
            kind != SupportedAttachmentFormats.Kind.IMAGE) {
            try {
                OfflineMemoryIndex(db).indexSelectedExcerpt(
                    uri.toString(), "USER_SELECTED_" + result.source.uppercase() + ": " + result.text.take(8500))
            } catch (e: CancellationException) { throw e }
              catch (_: Exception) { /* Optional indexing must not block analysis. */ }
        }
        result
    }

    suspend fun inspectAll(uris: List<Uri>, question: String): String {
        require(uris.size in 1..4) { "Select between one and four files per message" }
        return uris.mapIndexed { i, uri ->
            val evidence = try { inspect(uri, question) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                SelectedFileEvidence("File " + (i + 1), "unreadable",
                    "File was not inspected: " + e.javaClass.simpleName, false)
            }
            "Attachment " + (i + 1) + " | " + evidence.name + " | " + evidence.source +
                " | content_read=" + evidence.contentRead + "\n" + evidence.text.take(10000)
        }.joinToString("\n\n").take(23000)
    }
}

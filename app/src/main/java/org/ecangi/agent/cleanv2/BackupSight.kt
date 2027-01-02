package org.ecangi.agent.cleanv2

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.Base64
import kotlinx.coroutines.CancellationException
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ProviderFailure
import org.ecangi.agent.iaaa.ask
import org.ecangi.agent.iaaa.provider.BackupMind
import org.ecangi.agent.iaaa.provider.ModelExam
import org.ecangi.agent.iaaa.provider.SentPictures
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import kotlin.coroutines.coroutineContext

/**
 * A picture the owner attached himself, read by his backup model when Gemini cannot. It needs his consent to share
 * everything and a model that passed the picture test. Photos and PDF pages he approved for Gemini by name stay there.
 */
internal object BackupSight {
    private const val WIDTH = 360
    private const val HEIGHT = 140
    private const val TEXT_SIZE = 84f
    private const val LEFT = 40f
    private const val BASELINE = 100f
    private const val QUALITY = 100
    private const val SMALLEST = 10_000
    private const val LARGEST = 99_999

    suspend fun exam(provider: LLMProvider): Boolean {
        val digits = (SMALLEST..LARGEST).random().toString()
        return ModelExam.sees(provider, Base64.encodeToString(picture(digits), Base64.NO_WRAP), digits)
    }

    internal fun picture(digits: String): ByteArray {
        val bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).apply {
            drawColor(Color.WHITE)
            val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
            drawText(digits, LEFT, BASELINE, ink.apply { textSize = TEXT_SIZE })
        }
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, QUALITY, it) }.toByteArray()
    }

    /** His attached pictures travel beside his words to a mind that sees; returns the line that tells it so. */
    suspend fun attach(context: Context, shots: List<VisionReading.Shot>): String {
        val sent = coroutineContext[SentPictures]
        if (sent == null || SentPictures.seer(context) == null) return ""
        shots.forEach { sent.add(it.parts) }
        val long = shots.filter { it.parts.size > 1 }.joinToString("") {
            " ${it.name} is one long picture sent in ${it.parts.size} parts that follow each other." }
        return "\n" + SentPictures.MARK + long
    }

    /** A written description is a help, not a condition, for a mind that sees the picture itself. */
    suspend fun described(context: Context, describe: suspend () -> String): String =
        described(SentPictures.leads(context), describe)

    internal suspend fun described(seesItself: Boolean, describe: suspend () -> String): String = runCatching {
        describe()
    }.getOrElse { e ->
        if (!seesItself || e !is Exception || e is CancellationException) throw e
        "(No description: only the picture itself. If it did not reach you, tell the owner so and describe nothing.)"
    }

    suspend fun orElse(context: Context, pieces: List<ByteArray>, question: String,
                       gemini: suspend (List<ByteArray>) -> String): String =
        first({ gemini(pieces) }) {
            BackupMind.of(context)?.takeIf { it.model.shareAll && it.model.sees }?.let { mind ->
                look(mind.provider(context), mind.model.name, pieces.map { Base64.encodeToString(it, Base64.NO_WRAP) },
                    question)
            }
        }

    /** Pure order: Gemini, then his model, otherwise Gemini's own error. His budget or Stop ends it at once. */
    internal suspend fun first(gemini: suspend () -> String, backup: suspend () -> String?): String {
        val outcome = runCatching { gemini() }
        val error = outcome.exceptionOrNull()
        val final = error == null || error is CancellationException || error is ProviderFailure.Unavailable
        return if (final) outcome.getOrThrow() else backup() ?: outcome.getOrThrow()
    }

    internal suspend fun look(provider: LLMProvider, name: String, pieces: List<String>, question: String): String? {
        val ask = "Examine this image carefully. Describe visible objects, layout and readable text. Do not invent " +
            "details; mark uncertainty. " + (if (pieces.size == 1) "" else
                "It is one long picture in ${pieces.size} parts that follow " +
            "each other; the edge of each part repeats, so read a repeated line once. ") + VisionReading.READING_RULE +
                "User question: " + question
        val message = JSONObject().put("role", "user")
            .put("content", ModelExam.parts(ask, pieces.map { "data:image/jpeg;base64,$it" }))
        val reply = runCatching { provider.ask(JSONArray().put(message)).content }
        (reply.exceptionOrNull() as? CancellationException)?.let { throw it }
        (reply.exceptionOrNull() as? ProviderFailure.Unavailable)?.let { throw it }
        return reply.getOrNull()?.takeIf { it.isNotBlank() }?.let { "[Read by $name, not by Gemini]\n$it" }
    }
}

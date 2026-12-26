package org.ecangi.agent.cleanv2

import android.content.Context
import org.ecangi.agent.GroqKeyStore
import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64

/** What Eagle asks when he shows it pictures or scanned pages, and the answer as words. */
internal object VisionReading {
    private const val QUESTION = 2000

    /** One picture; [parts] holds more than one when a very long picture is sent in pieces. */
    class Shot(val name: String, val parts: List<ByteArray>)

    /** IMG-04, 05, 07, 10, 11: tables stay tables, chart numbers are printed or called estimates, gaps are named. */
    const val READING_RULE = "Write a table row by row with its column names. For a chart give its axes and " +
        "units and the printed values; call a value read from the drawing an estimate. For a screenshot name the app or " +
        "page when it shows, and give the messages, choices and errors on it. Where words or numbers cannot be " +
        "read, write [unreadable] and say where in the picture; never fill them from guesswork. "

    suspend fun of(context: Context, shots: List<Shot>, question: String): String {
        val client = GeminiVisionClient({ GroqKeyStore(context, "gemini").read() })
        return FilePickerHelper.visionTextFromResponse(client.generate(body(shots, question).toString()))
            .takeIf { it.isNotBlank() } ?: error("Gemini Vision returned no image description")
    }

    /** Pure: the request; every picture is announced by its number and name before it. */
    fun body(shots: List<Shot>, question: String): JSONObject {
        require(shots.isNotEmpty() && shots.all { it.parts.isNotEmpty() })
        val parts = JSONArray().put(words("Examine " + (if (shots.size == 1) "this image" else
            "these ${shots.size} pictures, in order,") + " carefully. Describe visible objects, layout and readable " +
            "text. Do not invent details; mark uncertainty. " + READING_RULE +
            (if (shots.size > 1) "Compare the pictures by number. " else "") +
            "User question: " + question.take(QUESTION)))
        shots.forEachIndexed { index, shot ->
            if (shots.size > 1 || shot.parts.size > 1) parts.put(words(announced(index + 1, shot)))
            shot.parts.forEach { jpeg -> parts.put(JSONObject().put("inline_data", JSONObject()
                .put("mime_type", "image/jpeg").put("data", Base64.getEncoder().encodeToString(jpeg)))) }
        }
        return JSONObject().put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
    }

    private fun announced(number: Int, shot: Shot) = "Picture $number (${shot.name})" + if (shot.parts.size == 1) ":"
        else ", a long one in ${shot.parts.size} parts that follow each other; the edge of each part repeats, " +
            "so read a repeated line once:"

    private fun words(text: String) = JSONObject().put("text", text)
}

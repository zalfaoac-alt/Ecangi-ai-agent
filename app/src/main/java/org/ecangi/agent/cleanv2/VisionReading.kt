package org.ecangi.agent.cleanv2

import android.content.Context
import org.ecangi.agent.GroqKeyStore
import org.ecangi.agent.iaaa.governance.StrictLocal
import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64

/** What Eagle asks when he shows it pictures or scanned pages, and the answer as words. */
internal object VisionReading {
    /** One picture (without a [name] when that is private); [parts] holds more than one when a very long picture is sent in pieces. */
    class Shot(val name: String, val parts: List<ByteArray>)

    /** IMG-04, 05, 07, 10, 11: tables stay tables, chart numbers are printed or called estimates, gaps are named. */
    const val READING_RULE = "Write a table row by row with its column names. For a chart give its axes and " +
        "units and the printed values; call a value read from the drawing an estimate. For a screenshot name the app or " +
        "page when it shows, and give the messages, choices and errors on it. Where words or numbers cannot be " +
        "read, write [unreadable] and say where in the picture; never fill them from guesswork. "

    suspend fun of(context: Context, shots: List<Shot>, question: String): String {
        StrictLocal.requireOutside()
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
            "User question: " + question))
        pictures(shots).forEach(parts::put)
        return JSONObject().put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
    }

    /** Pure: the pictures, each with its number before it, so that the pieces of one are never taken for another. */
    fun pictures(shots: List<Shot>): List<JSONObject> = ArrayList<JSONObject>().also { parts ->
        shots.forEachIndexed { index, shot ->
            if (shots.size > 1 || shot.parts.size > 1) parts.add(words(announced(index + 1, shot)))
            shot.parts.forEach { jpeg -> parts.add(JSONObject().put("inline_data", JSONObject()
                .put("mime_type", "image/jpeg").put("data", Base64.getEncoder().encodeToString(jpeg)))) }
        }
    }

    private fun announced(number: Int, shot: Shot) = "Picture $number" + (if (shot.name.isBlank()) "" else " (${shot.name})") + if (shot.parts.size == 1) ":"
        else ", a long one in ${shot.parts.size} parts that follow each other; the edge of each part repeats, " +
            "so read a repeated line once:"

    private fun words(text: String) = JSONObject().put("text", text)
}

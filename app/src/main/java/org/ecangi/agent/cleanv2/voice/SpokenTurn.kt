package org.ecangi.agent.cleanv2.voice

import org.json.JSONArray
import org.json.JSONObject

/** Tells the mind that this answer will be heard, not seen, and that the question came through a microphone. */
internal object SpokenTurn {
    const val WORDS = "The owner is talking with you by voice: your answer is read aloud to him, and his words were " +
        "written down by a speech recognizer. Speak as in a conversation: the answer itself first, in short sentences that " +
        "are easy to follow by ear, as long as the matter needs. No tables, no headings, no lists of links; say numbers " +
        "and dates the way a person says them. The recognizer can mishear: read his words for what he most likely said, " +
        "and when a name, a number or a date that decides the outcome is unclear, ask about that one thing. What he says " +
        "in the conversation has the same weight as what he writes, and an act that needs his approval still needs it."

    fun hinted(messages: JSONArray, talking: Boolean = TalkSwitch.on.value): JSONArray = if (!talking) messages
        else JSONArray(messages.toString()).put(JSONObject().put("role", "system").put("content", WORDS))
}

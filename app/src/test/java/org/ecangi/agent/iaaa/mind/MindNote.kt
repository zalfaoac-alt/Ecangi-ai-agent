package org.ecangi.agent.iaaa.mind

import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ToolPermission
import org.json.JSONArray
import org.json.JSONObject

/** For tests: a mind that read his message and wrote down a limit in his own words, as the real one does. */
internal object MindNote {
    val tool get() = OwnerRequest.Tool()
    val permission = OwnerRequest.NAME to ToolPermission.READ_ONLY

    fun limit(kind: OwnerRequest.Limit, hisWords: String) = NativeToolCall("note-${kind.id}", OwnerRequest.NAME,
        JSONObject().put("goal", "what he asked").put("limits", JSONArray()
            .put(JSONObject().put("kind", kind.id).put("his_words", hisWords))).toString())
}

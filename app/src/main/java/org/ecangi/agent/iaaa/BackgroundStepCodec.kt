package org.ecangi.agent.iaaa

import org.json.JSONArray
import org.json.JSONObject

/** How the steps of a background task are kept; steps saved by an older version are read as his own, without a text. */
internal object BackgroundStepCodec {
    fun encode(steps: List<BackgroundTaskStore.Step>) = JSONArray().also { rows ->
        steps.forEach { step ->
            rows.put(JSONObject().put("id", step.id)
                .put("instruction", step.instruction).put("state", step.state.name)
                .put("discarded", step.discarded)
                .put("completedAt", step.completedAt).put("text", step.text)
                .put("verification", step.verification).put("own", step.own).put("asked", step.asked)
                .put("citations", JSONArray().also { verified ->
                    step.citations.forEach { sentence ->
                        verified.put(JSONObject().put("text", sentence.text)
                            .put("quote", sentence.quote)
                            .put("sourceId", sentence.sourceId))
                    }
                }))
        }
    }

    fun decode(rows: JSONArray): List<BackgroundTaskStore.Step> = (0 until rows.length()).map { j ->
        val row = rows.getJSONObject(j)
        val citations = row.optJSONArray("citations") ?: JSONArray()
        BackgroundTaskStore.Step(row.getString("id"), row.getString("instruction"),
            BackgroundTaskStore.StepState.valueOf(row.getString("state")),
            (0 until citations.length()).map { k ->
                val item = citations.getJSONObject(k)
                BackgroundTaskStore.Citation(item.getString("text"), item.getString("quote"), item.getString(
                    "sourceId"))
            }, row.optInt("discarded", 0),
            if (row.has("completedAt") && !row.isNull("completedAt")) row.getLong("completedAt") else null,
            row.optString("text"), row.opt("verification") as? String, row.optBoolean("own", true),
                row.opt("asked") as? String)
    }
}

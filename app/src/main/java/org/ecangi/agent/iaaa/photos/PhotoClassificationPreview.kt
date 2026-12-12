package org.ecangi.agent.iaaa.photos

import org.json.JSONArray
import org.json.JSONObject

/** Binds suggestions to a known batch and exact owner categories. Does not authorize or perform file changes. */
internal object PhotoClassificationPreview {
    const val NAME = "photos_classification_preview"
    const val DESCRIPTION = "Preview photo groups from the categories the owner described, in any language. " +
        "Use IDs observed with photos_find and base assignments on available evidence. Do not infer a family member or employer " +
        "from appearance alone. When image contents are needed, use photos_describe only through its existing photo consent. " +
        "Leave ambiguous or unknown photos unassigned. Show the proposed groups and items to review; do not move or delete " +
        "anything on a preview request. This tool proposes changes; it never performs them."
    const val SCHEMA = """{"type":"object","additionalProperties":false,"properties":{
        "ids":{"type":"array","items":{"type":"integer"},"minItems":1,"maxItems":60},
        "categories":{"type":"array","items":{"type":"string"},"minItems":1,"maxItems":12},
        "assignments":{"type":"array","items":{"type":"object","additionalProperties":false,
            "properties":{"id":{"type":"integer"},"category":{"type":["string","null"]}},"required":["id","category"]}}
    },"required":["ids","categories","assignments"]}"""

    fun requested(args: JSONObject): List<Long> {
        require(args.length() == 3)
        val selected = requireNotNull(args.optJSONArray("ids"))
        require(selected.length() in 1..60)
        return (0 until selected.length()).map { id(selected.opt(it)) }.also {
            require(it.distinct().size == it.size)
        }
    }

    fun build(args: JSONObject, available: Set<Long>): JSONObject {
        val selected = requested(args)
        require(selected.all { it in available })
        val labels = requireNotNull(args.optJSONArray("categories"))
        require(labels.length() in 1..12)
        val categories = (0 until labels.length()).map { i ->
            val label = requireNotNull(labels.opt(i) as? String)
            require(PhotoLogic.safeAlbum(label) == label && label.none { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() })
            label
        }
        require(categories.map { it.lowercase(java.util.Locale.ROOT) }.distinct().size == categories.size)
        val groups = categories.associateWith { mutableListOf<Long>() }
        val assigned = mutableSetOf<Long>()
        val reviewed = mutableSetOf<Long>()
        val suggestions = requireNotNull(args.optJSONArray("assignments"))
        require(suggestions.length() <= selected.size)
        for (index in 0 until suggestions.length()) {
            val row = requireNotNull(suggestions.optJSONObject(index))
            require(row.length() == 2 && row.has("category"))
            val id = id(row.opt("id"))
            require(id in selected && reviewed.add(id))
            if (!row.isNull("category")) {
                val group = requireNotNull(groups[requireNotNull(row.opt("category") as? String)])
                group.add(id)
                assigned.add(id)
            }
        }
        return JSONObject().put("status", "PREVIEW_ONLY").put("changed", false)
            .put("groups", JSONArray().apply { groups.forEach { (category, ids) ->
                put(JSONObject().put("category", category).put("ids", JSONArray(ids)))
            } })
            .put("needs_review", JSONArray(selected.filterNot { it in assigned }))
    }

    private fun id(value: Any?): Long = when (value) {
        is Long -> value
        is Int -> value.toLong()
        else -> throw IllegalArgumentException("Expected an exact photo ID")
    }.also { require(it > 0) }
}

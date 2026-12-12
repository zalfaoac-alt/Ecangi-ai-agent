package org.ecangi.agent.iaaa.photos

import org.json.JSONArray
import org.json.JSONObject

/** Binds suggestions to a known batch and exact owner categories. Does not authorize or perform file changes. */
internal object PhotoClassificationPreview {
    const val NAME = "photos_classification_preview"
    const val DESCRIPTION = "Preview photo groups from the categories the owner described, in any language. " +
        "Use IDs observed with photos_find and base assignments on available evidence. Do not infer a family member or employer " +
        "from appearance alone. When image contents are needed, use photos_describe only through its existing photo consent. " +
        "Include exactly one assignment for every supplied ID; use category:null for an ambiguous or unknown photo. " +
        "Show the proposed groups and items to review; do not move or delete " +
        "anything on a preview request. This tool proposes changes; it never performs them."
    const val SCHEMA = """{"type":"object","additionalProperties":false,"properties":{
        "ids":{"type":"array","items":{"type":"integer"},"minItems":1,"maxItems":60},
        "categories":{"type":"array","items":{"type":"string"},"minItems":1,"maxItems":12},
        "assignments":{"type":"array","items":{"type":"object","additionalProperties":false,
            "properties":{"id":{"type":"integer"},"category":{"type":["string","null"]}},"required":["id","category"]}}
    },"required":["ids","categories","assignments"]}"""

    private class Invalid(val code: String, message: String) : IllegalArgumentException(message)

    private fun valid(state: Boolean, code: String, correction: String) {
        if (!state) throw Invalid(code, correction)
    }

    fun execute(args: JSONObject, available: (List<Long>) -> Set<Long>): JSONObject = try {
        build(args, available(requested(args)))
    } catch (e: Invalid) {
        JSONObject().put("status", "error").put("changed", false)
            .put("error", JSONObject().put("code", e.code).put("message", e.message))
    }

    fun observedIds(output: String): List<Long> = try {
        val photos = JSONObject(output).optJSONArray("photos") ?: JSONArray()
        (0 until photos.length()).mapNotNull { index ->
            val value = photos.optJSONObject(index)?.opt("id")
            when (value) { is Int -> value.toLong(); is Long -> value; else -> null }?.takeIf { it > 0 }
        }
    } catch (_: org.json.JSONException) { emptyList() }

    fun allowedIds(args: JSONObject, observed: Set<Long>) = try {
        requested(args).all { it in observed }
    } catch (_: Invalid) { true } // Let the tool return the exact validation error.

    fun requested(args: JSONObject): List<Long> {
        valid(args.keys().asSequence().all { it in setOf("ids", "categories", "assignments") },
            "EXTRA_FIELD", "Use only ids, categories, and assignments.")
        val selected = args.optJSONArray("ids") ?: throw Invalid("MISSING_IDS", "Supply an ids array from photos_find.")
        valid(selected.length() in 1..60, "INVALID_IDS", "Supply 1 to 60 unique ids returned by photos_find.")
        return (0 until selected.length()).map { id(selected.opt(it)) }.also {
            valid(it.distinct().size == it.size, "DUPLICATE_ID", "List each selected id only once.")
        }
    }

    fun build(args: JSONObject, available: Set<Long>): JSONObject {
        val selected = requested(args)
        valid(selected.all { it in available }, "UNKNOWN_ID", "Call photos_find again and use only available IDs it returned.")
        val labels = args.optJSONArray("categories") ?: throw Invalid("MISSING_CATEGORIES", "Supply the owner's category names as an array.")
        valid(labels.length() in 1..12, "INVALID_CATEGORIES", "Supply 1 to 12 distinct category names.")
        val categories = (0 until labels.length()).map { i ->
            val label = labels.opt(i) as? String ?: throw Invalid("INVALID_CATEGORY", "Use a string for each category.")
            valid(PhotoLogic.safeAlbum(label) == label && label.none { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() },
                "INVALID_CATEGORY", "A category must be a non-empty folder name, not a path or control text.")
            label
        }
        valid(categories.map { it.lowercase(java.util.Locale.ROOT) }.distinct().size == categories.size,
            "DUPLICATE_CATEGORY", "List each category only once.")
        val groups = categories.associateWith { mutableListOf<Long>() }
        val reviewed = mutableSetOf<Long>()
        val suggestions = args.optJSONArray("assignments") ?: throw Invalid("MISSING_ASSIGNMENT", "Assign each selected id exactly once; use category:null if uncertain.")
        for (index in 0 until suggestions.length()) {
            val row = suggestions.optJSONObject(index) ?: throw Invalid("INVALID_ASSIGNMENT", "Each assignment must be an object with id and category.")
            valid(row.keys().asSequence().all { it == "id" || it == "category" }, "EXTRA_FIELD", "Each assignment uses only id and category.")
            valid(row.has("category"), "MISSING_ASSIGNMENT", "Supply category for every id, using null if uncertain.")
            val id = id(row.opt("id"))
            valid(id in selected, "UNKNOWN_ID", "An assignment can only use an id in the requested batch.")
            valid(reviewed.add(id), "DUPLICATE_ASSIGNMENT", "Assign each selected id once.")
            if (!row.isNull("category")) {
                val category = row.opt("category") as? String ?: throw Invalid("UNKNOWN_CATEGORY", "Use a category string or null.")
                val group = groups[category] ?: throw Invalid("UNKNOWN_CATEGORY", "Use a name exactly as supplied in categories, or null if uncertain.")
                group.add(id)
            }
        }
        valid(reviewed.containsAll(selected), "MISSING_ASSIGNMENT", "Include an assignment for every selected ID, using category:null for review.")
        val assigned = groups.values.flatten().toSet()
        return JSONObject().put("status", "PREVIEW_ONLY").put("changed", false)
            .put("groups", JSONArray().apply { groups.forEach { (category, ids) ->
                put(JSONObject().put("category", category).put("ids", JSONArray(ids)))
            } })
            .put("needs_review", JSONArray(selected.filterNot { it in assigned }))
    }

    private fun id(value: Any?): Long = when (value) {
        is Long -> value
        is Int -> value.toLong()
        else -> throw Invalid("INVALID_ID", "Use exact positive integer IDs returned by photos_find.")
    }.also { valid(it > 0, "INVALID_ID", "Use exact positive integer IDs returned by photos_find.") }
}

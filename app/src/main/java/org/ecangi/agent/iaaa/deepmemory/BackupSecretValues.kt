package org.ecangi.agent.iaaa.deepmemory

import org.json.JSONArray
import org.json.JSONObject

/** Apply the same backup policy to nested free-form values without changing record references or JSON types. */
internal object BackupSecretValues {
    private val identityFields = setOf("id", "project", "contradicts", "slot")
    /** A named key or token with its value (the group), also inside JSON. */
    internal val credentialValue = Regex("(?iu)\\b(?:api[ _-]?key|access[ _-]?token|refresh[ _-]?token|client[ _-]?secret|authorization)" +
        "[\"']?\\s*[:=]\\s*[\"']?(?:(?:bearer|basic)\\s+)?([^\\s&,;\"'{}\\[\\]]{4,})")
    private val credential = Regex("(?iu)\\b(?:api[ _-]?key|access[ _-]?token|refresh[ _-]?token|authorization)\\s*[:=]\\s*(?:bearer\\s+)?[^\\s&,;]+")
    private val queryCredential = Regex("(?iu)([?&](?:password|api_key|access_token|refresh_token|token|sig|signature)=)[^&\\s#]+")

    /** "Bearer …", "token: …", "secret: …" when what follows looks like a key, so that "token: what is it" stays. */
    private val bareToken = Regex("(?iu)\\b(?:bearer\\s+|(?:secret|token)[\"']?\\s*[:=]\\s*[\"']?)" +
        "(?=\\S*[0-9])(?=\\S*\\p{L})[^\\s&,;\"'{}\\[\\]]{12,}")

    fun text(value: String): String = SecretFilter.mask(value)
        .let { credential.replace(it, "•••") }
        .let { queryCredential.replace(it) { m -> m.groupValues[1] + "REDACTED" } }

    /** Where a named credential stands, or one inside an address: a public service gets none of them. */
    fun credentialSpans(value: String): List<IntRange> = listOf(credentialValue, credential, queryCredential, bareToken)
        .flatMap { p -> p.findAll(value).map { it.range }.toList() }

    fun objectCopy(value: JSONObject): JSONObject = JSONObject().apply {
        value.keys().forEach { key -> put(key, if (key in identityFields) value.get(key) else copy(value.get(key))) }
    }

    fun array(value: JSONArray): JSONArray = JSONArray().apply {
        for (i in 0 until value.length()) put(copy(value.get(i)))
    }

    fun verification(value: String): String? {
        if (value == "legacy-lines") return value
        val parsed = try { JSONObject(value) } catch (_: org.json.JSONException) { return null }
        return objectCopy(parsed).toString()
    }

    private fun copy(value: Any): Any = when (value) {
        is String -> text(value)
        is JSONObject -> objectCopy(value)
        is JSONArray -> array(value)
        else -> value
    }
}

package org.ecangi.agent.iaaa.deepmemory

import org.json.JSONArray
import org.json.JSONObject

private const val NAMED_CREDENTIAL = "api[ _-]?key|access[ _-]?token|refresh[ _-]?token|id[ _-]?token|client[ _-]?secret|" +
    "private[ _-]?key|authorization|passwd|pwd|cookie"
private val queryCredential = Regex("(?iu)([?&](?:password|api_key|access_token|refresh_token|token|sig|signature)=)[^&\\s#]+")

/** Where a named credential stands in a text, or one inside an address. A public search gets none of them. */
internal object SearchCredentials {
    /** In a search "token: what is it" is a question; [bareToken] and the password labels find those values. */
    private val searchCredential = Regex("(?iu)\\b(?:$NAMED_CREDENTIAL)[\"']?\\s*[:=]\\s*[\"']?(?:(?:bearer|basic)\\s+)?[^\\s&,;\"'{}\\[\\]]+")
    private val searchQuoted = Regex("(?iu)\\b(?:$NAMED_CREDENTIAL|token)[\"']?\\s*[:=]\\s*(?:\"(?:\\\\.|[^\"\\\\])*\"|'(?:\\\\.|[^'\\\\])*')")
    /** "Bearer …", "token: …", "secret: …" when what follows looks like a value, so that "token: what is it" stays. */
    private val bareToken = Regex("(?iu)\\b(?:bearer\\s+(?=\\S*[0-9])(?=\\S*\\p{L})[^\\s&,;\"'{}\\[\\]]{12,}|" +
        "(?:secret|token)[\"']?\\s*[:=]\\s*[\"']?(?=\\S*[0-9]|\\S{16})[^\\s&,;\"'{}\\[\\]]+)")

    fun spans(value: String): List<IntRange> = listOf(searchQuoted, searchCredential, queryCredential, bareToken)
        .flatMap { p -> p.findAll(value).map { it.range }.toList() }
}

/** Apply the same backup policy to nested free-form values without changing record references or JSON types. */
internal object BackupSecretValues {
    private val identityFields = setOf("id", "project", "contradicts", "slot")
    private const val LABEL = "(?:$NAMED_CREDENTIAL|password|token)"
    /** A named key or token with its value (the group), also inside JSON. */
    internal val credentialValue = Regex("(?iu)\\b$LABEL[\"']?\\s*[:=]\\s*[\"']?" +
        "(?:(?:bearer|basic)\\s+)?([^\\s&,;\"'{}\\[\\]]+)")
    private val quoted = listOf(
        Regex("(?iu)\\b$LABEL[\"']?\\s*[:=]\\s*\"(?:\\\\.|[^\"\\\\])*\""),
        Regex("(?iu)\\b$LABEL[\"']?\\s*[:=]\\s*'(?:\\\\.|[^'\\\\])*'"))
    private val credentialFields = setOf("apikey", "accesstoken", "refreshtoken", "idtoken", "clientsecret",
        "privatekey", "authorization", "password", "passwd", "pwd", "token", "cookie", "secret", "otp", "pin", "cvv", "cvc", "passcode")

    internal fun namedSpans(text: String): List<IntRange> =
        quoted.flatMap { it.findAll(text).map { match -> match.range } } +
            credentialValue.findAll(text).filterNot { it.groupValues[1] == "REDACTED" }.map { it.range }

    internal fun hasQueryCredential(text: String): Boolean = queryCredential.containsMatchIn(text)
    internal fun redactQuery(text: String): String = queryCredential.replace(text) { it.groupValues[1] + "REDACTED" }

    fun credentialsOnly(value: String): String {
        val keys = SecretFilter.maskKeyShapes(redactQuery(value))
        val whole = quoted.fold(keys) { text, pattern -> pattern.replace(text, "•••") }
        return credentialValue.replace(whole) { if (it.groupValues[1] == "REDACTED") it.value else "•••" }
    }

    fun text(value: String): String = credentialsOnly(SecretFilter.mask(value))

    /** A public service gets neither a named credential nor one that stands in an address. */
    fun withoutCredentials(value: String): String {
        val whole = quoted.fold(value) { text, pattern -> pattern.replace(text, "") }
        return queryCredential.replace(credentialValue.replace(whole, ""), "")
    }

    internal fun credentialField(key: String): Boolean =
        key.lowercase(java.util.Locale.ROOT).replace(Regex("[ _-]+"), "") in credentialFields

    /** An opaque credential cannot be inferred from its value alone; named JSON fields are explicitly unavailable. */
    fun objectCopy(value: JSONObject): JSONObject = JSONObject().apply {
        value.keys().forEach { key ->
            val raw = value.get(key)
            put(key, when {
                // Preserve scalar identifiers; a container at an identity-named key is still data
                // that must pass the same recursive credential filter as every other container.
                key in identityFields && raw !is JSONObject && raw !is JSONArray -> raw
                credentialField(key) -> if (raw is String) "•••" else JSONObject.NULL
                else -> copy(raw)
            })
        }
    }

    fun array(value: JSONArray): JSONArray = JSONArray().apply {
        for (i in 0 until value.length()) put(copy(value.get(i)))
    }

    fun verification(value: String): String? {
        if (value == "legacy-lines") return value
        val parsed = try { JSONObject(value) } catch (_: org.json.JSONException) { null }
        return parsed?.let { objectCopy(it).toString() }
    }

}

private fun copy(value: Any): Any = when (value) {
    is String -> BackupSecretValues.text(value)
    is JSONObject -> BackupSecretValues.objectCopy(value)
    is JSONArray -> BackupSecretValues.array(value)
    else -> value
}

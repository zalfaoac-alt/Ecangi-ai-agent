package org.ecangi.agent.iaaa.radar

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.time.Instant
import java.time.OffsetDateTime

internal data class RadarConfig(
    val country: String,
    val appName: String,
    val recurring: Boolean,
    val notifications: Boolean,
    val approved: Boolean = false,
    val weights: MatchWeights = MatchWeights(),
    val semanticConsent: RadarSemanticConsent? = null
) {
    /** The same search asks the source for the same country; the other settings do not change what was read. */
    fun sameSearch(other: RadarConfig): Boolean = country.trim().equals(other.country.trim(), ignoreCase = true)

    override fun toString(): String =
        "RadarConfig(recurring=$recurring, notifications=$notifications, approved=$approved)"
}

/** A fixed public read-only query; no inferred private profile data or arbitrary destination. */
internal object ReliefWebAdapter {
    const val ID = "reliefweb"
    private const val ENDPOINT = "https://api.reliefweb.int/v2/jobs"
    private const val LIMIT = 100
    private const val MAX_COUNTRY = 100
    private const val MAX_APP_NAME = 128
    private const val HTTPS_PORT = 443
    private const val SUCCESS = 200
    // API field paths, not local filenames.
    private const val CREATED_FIELD = "date." + "created"
    private val hosts = setOf("reliefweb.int", "www.reliefweb.int")

    /** A published notice whose link or number cannot be trusted was not reviewed; a withdrawn one simply ended. */
    private class RefusedNotice : IllegalArgumentException()

    data class Request(val endpoint: String, val body: String)

    fun policy(approved: Boolean) = SourcePolicy(ID, ID, hosts, AcquisitionMethod.API,
        if (approved) SourcePermission.VERIFIED else SourcePermission.UNKNOWN,
        official = true, approvalRequired = true, approved = approved)

    fun request(config: RadarConfig, offset: Int = 0): Request? {
        if (!config.approved || !validAppName(config.appName) || !validCountry(config.country)) return null
        val body = JSONObject()
            .put("profile", "list")
            .put("limit", LIMIT)
            .put("offset", offset)
            .put("filter", JSONObject().put("field", "country.name").put("value", config.country.trim()))
            .put("sort", JSONArray(listOf("$CREATED_FIELD:desc")))
            .put("fields", JSONObject().put("include", JSONArray(listOf(
                "title", "url", "status", CREATED_FIELD, "date.closing", "source.name", "country.name", "type.name"))))
        return Request(ENDPOINT, body.toString())
    }

    fun parse(body: String, now: Instant, offset: Int = 0): AcquisitionResult = try {
        val root = JSONObject(body)
        val data = root.getJSONArray("data")
        val count = root.getInt("count")
        val total = root.getInt("totalCount")
        require(offset >= 0 && count == data.length() && count in 0..LIMIT && total >= count)
        require(count == 0 || total >= offset + count)
        require(count != 0 || total <= offset)
        var malformed = false
        var unread = false
        var filtered = 0
        val notices = (0 until count).mapNotNull { index ->
            try {
                parseRow(data.getJSONObject(index), now).also { if (it == null) filtered++ }
            } catch (_: RefusedNotice) {
                unread = true
                filtered++
                null
            } catch (_: Exception) {
                unread = true
                malformed = true
                null
            }
        }
        if (malformed && notices.isEmpty()) AcquisitionResult.Unavailable(SourceFailure.ACCESS_FAILED)
        else {
            val next = (offset + count).takeIf { it < total }
            AcquisitionResult.Found(notices, next != null || unread, next,
                SourceFailure.ACCESS_FAILED.takeIf { unread }, filtered)
        }
    } catch (_: Exception) {
        AcquisitionResult.Unavailable(SourceFailure.ACCESS_FAILED)
    }

    private fun parseRow(row: JSONObject, now: Instant): Pair<OpportunityNotice, SourceEvidence>? {
        val fields = row.getJSONObject("fields")
        val url = fields.getString("url")
        val uri = URI(url)
        val id = row.get("id").toString()
        val validId = id.isNotEmpty() && id.all(Char::isDigit)
        if (fields.getString("status") != "published") return null
        if (!validUrl(uri) || !validId) throw RefusedNotice()
        val title = fields.getString("title").trim()
        val date = fields.optJSONObject("date")
        val types = names(fields, "type")
        val category = when {
            types == listOf("Job") -> NoticeCategory.VERIFIED_VACANCY
            types == listOf("Consultancy") -> NoticeCategory.CONSULTANCY
            else -> NoticeCategory.STRATEGIC_TARGET
        }
        val structured = category != NoticeCategory.STRATEGIC_TARGET
        val notice = OpportunityNotice(ID, id, category, title, names(fields, "country").joined(),
            instant(date, "created"), instant(date, "closing"),
            if (structured) Audience.INDIVIDUAL else Audience.UNKNOWN, null, url,
            if (structured) NoticeOrigin.STRUCTURED_OFFICIAL else NoticeOrigin.LEAD, names(fields, "source").joined())
        val receipt = SourceEvidence(ID, "$ID:$id:$now", url, title, fields.getString("title"), now,
            SUCCESS, notice.takeIf { structured })
        return notice to receipt
    }

    private fun validAppName(name: String): Boolean =
        name.length in 1..MAX_APP_NAME && name.none { it.isWhitespace() || it.isISOControl() }

    private fun validCountry(country: String): Boolean =
        country.trim().length in 1..MAX_COUNTRY && country.none { it.isISOControl() }

    private fun validUrl(uri: URI): Boolean = uri.scheme.equals("https", true) &&
        uri.host?.lowercase() in hosts && uri.userInfo == null && uri.port in setOf(-1, HTTPS_PORT)

    private fun names(fields: JSONObject, key: String): List<String> {
        val array = fields.optJSONArray(key) ?: return emptyList()
        return (0 until array.length()).mapNotNull {
            array.optJSONObject(it)?.optString("name")?.trim()?.takeIf(String::isNotEmpty)
        }
    }

    private fun List<String>.joined(): String? = joinToString(", ").takeIf(String::isNotBlank)

    private fun instant(date: JSONObject?, key: String): Instant? =
        date?.optString(key)?.takeIf(String::isNotBlank)?.let { value ->
            runCatching { OffsetDateTime.parse(value).toInstant() }.getOrNull()
        }
}

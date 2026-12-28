package org.ecangi.agent.iaaa.radar

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

/** Versioned strict state. Invalid or incompatible data must not masquerade as an empty radar. */
internal object RadarStateCodec {
    private const val VERSION = 1
    private const val SCAN = "scan"

    fun encode(state: RadarState): String = JSONObject()
        .put("version", VERSION).put("generation", state.generation).put("scanSerial", state.scanSerial)
        .put("config", state.config?.let(::configJson) ?: JSONObject.NULL)
        .put("records", JSONArray(state.records.map(RecordCodec::encode)))
        .putNullable("lastScanAt", state.lastScanAt?.toString()).putNullable("lastScanState", state.lastScanState?.name)
        .put("delivery", state.delivery.name).put("alertCount", state.alertCount)
        .put("unavailable", JSONObject(state.unavailable.mapValues { it.value.name }))
        .put("sourcesWithMore", JSONArray(state.sourcesWithMore.toList()))
        .put("reservedNotices", JSONArray(state.reservedNotices.map(RecordCodec::noticeJson))).toString()

    fun decode(text: String): RadarState {
        val root = requireNotNull(org.ecangi.agent.iaaa.StrictJson.objectOrNull(text))
        require(root.exactInt("version") == VERSION)
        require(root.has("config"))
        val generation = root.exactLong("generation")
        val serial = root.exactLong("scanSerial")
        val alertCount = root.exactInt("alertCount")
        require(generation >= 0 && serial >= 0 && alertCount >= 0)
        val failures = root.getJSONObject("unavailable")
        val state = RadarState(generation, if (root.isNull("config")) null else readConfig(root.getJSONObject("config")),
            root.getJSONArray("records").objects(RecordCodec::decode), root.optionalInstant("lastScanAt"),
            root.optional("lastScanState")?.let { ScanState.valueOf(it) }, serial,
            AlertDelivery.valueOf(root.getString("delivery")), alertCount,
            failures.keys().asSequence().associateWith { SourceFailure.valueOf(failures.getString(it)) },
            root.getJSONArray("sourcesWithMore").let { a -> (0 until a.length()).map(a::getString).toSet() },
            root.optJSONArray("reservedNotices")?.objects(RecordCodec::readNotice) ?: emptyList())
        // Saved before scans had an identity: which notices its last scan confirmed is unknown, so it is not current.
        val identified = root.getJSONArray("records").objects { it.has(SCAN) }.all { it }
        return if (identified) state else state.withoutScan()
    }

    private fun configJson(c: RadarConfig) = JSONObject().put("country", c.country).put("appName", c.appName)
        .put("recurring", c.recurring).put("notifications", c.notifications).put("approved", c.approved)
        .put("weights", JSONObject(c.weights.values.mapKeys { it.key.name }))
        .put("semanticConsent", c.semanticConsent?.let(::consentJson) ?: JSONObject.NULL)

    private fun readConfig(j: JSONObject) = RadarConfig(j.getString("country"), j.getString("appName"),
        j.exactBoolean("recurring"), j.exactBoolean("notifications"), j.exactBoolean("approved"),
        MatchWeights(MatchCriterion.entries.associateWith { j.getJSONObject("weights").getInt(it.name) }),
        j.optJSONObject("semanticConsent")?.let(::readConsent))

    private fun consentJson(c: RadarSemanticConsent) = JSONObject().put("provider", c.providerId)
        .put("profileRevision", c.profileRevision).put("factIds", JSONArray(c.factIds.sorted()))
        .put("recurring", c.recurring)

    private fun readConsent(j: JSONObject) = RadarSemanticConsent(j.getString("provider"),
        j.getString("profileRevision"), j.getJSONArray("factIds").strings(), j.exactBoolean("recurring"))

    private fun JSONArray.strings(): Set<String> = (0 until length()).map(::getString).toSet()

    private fun assessmentJson(a: RadarProfessionalAssessment) = JSONObject()
        .put("consent", consentJson(a.consent)).put("title", a.title)
        .put("verdict", a.verdict.name).putNullable("factId", a.factId)

    private fun readAssessment(j: JSONObject) = RadarProfessionalAssessment(readConsent(j.getJSONObject("consent")),
        j.getString("title"), ProfessionalVerdict.valueOf(j.getString("verdict")), j.optional("factId"))

    private object RecordCodec {
        fun encode(r: OpportunityRecord) = JSONObject().put("notice", noticeJson(r.notice))
            .put("verification", r.verification.name).put("evidence", JSONArray(r.evidence.map(::evidenceJson)))
            .putNullable("lastVerified", r.lastVerified?.toString()).put("decision",
                r.decision.name).put("notified", r.notified)
            .put("professional", r.professional?.let(::assessmentJson) ?: JSONObject.NULL).put(SCAN, r.scan)

        fun decode(j: JSONObject) = OpportunityRecord(readNotice(j.getJSONObject("notice")),
            Verification.valueOf(j.getString("verification")),
                j.getJSONArray("evidence").objects(::readEvidence).toSet(),
            j.optionalInstant("lastVerified"), OwnerDecision.valueOf(j.getString("decision")), j.exactBoolean("notified"),
            j.optJSONObject("professional")?.let(::readAssessment), scan(j))

        fun noticeJson(n: OpportunityNotice) = JSONObject().put("publisher", n.publisher)
            .putNullable("officialId", n.officialId).put("category", n.category.name).put("title", n.title)
            .putNullable("location", n.location).putNullable("publishedAt", n.publishedAt?.toString())
            .putNullable("deadline", n.deadline?.toString()).put("audience", n.audience.name)
            .putNullable("compensation", n.compensation).putNullable("applicationMethod", n.applicationMethod)
            .put("origin", n.origin.name).putNullable("organization", n.organization)

        fun readNotice(j: JSONObject) = OpportunityNotice(j.getString("publisher"), j.optional("officialId"),
            NoticeCategory.valueOf(j.getString("category")), j.getString("title"), j.optional("location"),
            j.optionalInstant("publishedAt"), j.optionalInstant("deadline"), Audience.valueOf(j.getString("audience")),
            j.optional("compensation"), j.optional("applicationMethod"), NoticeOrigin.valueOf(j.getString("origin")),
            j.optional("organization"))

        private fun evidenceJson(e: EvidenceReference) = JSONObject().put("sourceId", e.sourceId)
            .put("receiptId", e.receiptId).put("url", e.url).putNullable("quote", e.quote)
            .put("observedAt", e.observedAt.toString()).put("verified", e.verified).put(SCAN, e.scan)

        private fun readEvidence(j: JSONObject) = EvidenceReference(j.getString("sourceId"), j.getString("receiptId"),
            j.getString("url"), j.optional("quote"), Instant.parse(j.getString("observedAt")),
            j.exactBoolean("verified"), scan(j))

        private fun scan(j: JSONObject): Long = if (j.has(SCAN)) j.exactLong(SCAN) else 0
    }

    private fun JSONObject.exactBoolean(key: String): Boolean = requireNotNull(opt(key) as? Boolean) { "Invalid radar boolean: $key" }
    private fun JSONObject.exactInt(key: String): Int = requireNotNull(opt(key) as? Int) { "Invalid radar integer: $key" }
    private fun JSONObject.exactLong(key: String): Long = when (val value = opt(key)) {
        is Int -> value.toLong()
        is Long -> value
        else -> error("Invalid radar counter: $key")
    }

    private fun JSONObject.putNullable(key: String, value: String?) = put(key, value ?: JSONObject.NULL)
    private fun JSONObject.optional(key: String): String? {
        require(has(key))
        return if (isNull(key)) null else getString(key)
    }
    private fun JSONObject.optionalInstant(key: String): Instant? = optional(key)?.let(Instant::parse)
    private fun <T> JSONArray.objects(read: (JSONObject) -> T): List<T> =
        (0 until length()).map { read(getJSONObject(it)) }
}

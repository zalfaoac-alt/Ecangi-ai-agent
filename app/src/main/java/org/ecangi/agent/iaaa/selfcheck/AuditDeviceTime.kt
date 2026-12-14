package org.ecangi.agent.iaaa.selfcheck

import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.json.JSONException
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Independent FIXTURE oracle; both the clock receipt and visible English time must agree. */
internal object AuditDeviceTime {
    data class Reference(val instant: Instant, val zone: ZoneId)
    private val receiptFormat = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss", Locale.US)
    private val display = DateTimeFormatter.ofPattern("MMM d, h:mm a", Locale.US)
    private val timeToken = Regex("""(?<![\p{L}\p{Nd}])(?:Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec) [0-9]{1,2}, [0-9]{1,2}:[0-9]{2} (?:AM|PM)(?![\p{L}\p{Nd}])""")
    private val clockReceipt = Regex("""[0-9]{4}-[0-9]{2}-[0-9]{2} [0-9]{2}:[0-9]{2}:[0-9]{2} \S+""")

    fun evidence(reference: Reference, records: List<ToolExecutionRecord>, visible: String?): AuditRuleRegistry.Proof.DeviceTime {
        val expected = reference.instant.atZone(reference.zone)
        val record = records.singleOrNull { it.name == "get_time" && it.transportSuccess && it.success }
        val raw = try { record?.output?.let(::JSONObject) } catch (_: JSONException) { null }
        val local = raw?.opt("datetime") as? String
        val timezone = raw?.opt("timezone") as? String
        val receipt = if (raw?.opt("status") != "ok" || local == null || timezone == null || !clockReceipt.matches(local)) null
            else timezone == reference.zone.id && local.substringBeforeLast(' ') == receiptFormat.format(expected)
        val tokens = visible?.let { timeToken.findAll(it).map(MatchResult::value).toList() }
        val oneValue = tokens?.singleOrNull()?.let { it == display.format(expected) }
        val format = visible?.let { TrajectoryEvaluators.englishTime(it).pass && tokens?.size == 1 }
        return AuditRuleRegistry.Proof.DeviceTime(receipt, oneValue, format)
    }
}

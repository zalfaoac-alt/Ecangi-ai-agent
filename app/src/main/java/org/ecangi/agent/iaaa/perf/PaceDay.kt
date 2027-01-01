package org.ecangi.agent.iaaa.perf

import org.json.JSONArray
import org.json.JSONObject

/** The screen did not answer for [ms]; [where] is the place in Eagle's own code, never what he wrote. */
internal data class Freeze(val ms: Long, val where: List<String>)

/** What Eagle used of the phone since the last reading, as Android itself counts it. */
internal data class PhoneUse(val cpuMs: Long = 0, val awakeMs: Long = 0, val jobs: Long = 0, val received: Long = 0,
                             val sent: Long = 0) {
    operator fun plus(o: PhoneUse) = PhoneUse(cpuMs + o.cpuMs, awakeMs + o.awakeMs, jobs + o.jobs,
        received + o.received, sent + o.sent)

    /**
     * What was added since [before]. Android starts its counts again (a restart of the phone, a full charge), each on
     * its own: a count that went down is new from zero, never a negative use.
     */
    fun since(before: PhoneUse): PhoneUse {
        fun added(now: Long, then: Long) = if (now >= then) now - then else now
        return PhoneUse(added(cpuMs, before.cpuMs), added(awakeMs, before.awakeMs), added(jobs, before.jobs),
            added(received, before.received), added(sent, before.sent))
    }

    fun json(): JSONObject = JSONObject().put("cpu", cpuMs).put("awake", awakeMs).put("jobs", jobs)
        .put("rx", received).put("tx", sent)

    companion object {
        fun of(o: JSONObject?) = PhoneUse(o?.optLong("cpu") ?: 0, o?.optLong("awake") ?: 0, o?.optLong("jobs") ?: 0,
            o?.optLong("rx") ?: 0, o?.optLong("tx") ?: 0)
    }
}

/** One day of Eagle's speed on this phone. Numbers and places in the code only. */
internal data class PaceDay(
    val cold: List<Long> = emptyList(), val warm: List<Long> = emptyList(),
    val frames: Long = 0, val slow: Long = 0, val frozen: Long = 0,
    val touches: Long = 0, val late: Long = 0, val worstTouch: Long = 0,
    val freezes: Int = 0, val worst: Freeze? = null, val lowMemory: Int = 0, val use: PhoneUse = PhoneUse()
) {
    operator fun plus(o: PaceDay) = PaceDay((cold + o.cold).takeLast(STARTS), (warm + o.warm).takeLast(STARTS),
        frames + o.frames, slow + o.slow, frozen + o.frozen, touches + o.touches, late + o.late,
        maxOf(worstTouch, o.worstTouch), freezes + o.freezes, listOfNotNull(worst, o.worst).maxByOrNull { it.ms },
        lowMemory + o.lowMemory, use + o.use)

    fun json(): JSONObject = JSONObject().put("cold", JSONArray(cold)).put("warm", JSONArray(warm))
        .put("frames", frames).put("slow", slow).put("frozen", frozen)
        .put("touches", touches).put("late", late).put("worstTouch", worstTouch).put("freezes", freezes)
        .put("lowMemory", lowMemory).put("use", use.json())
        .apply { worst?.let { put("worst", JSONObject().put("ms", it.ms).put("where", JSONArray(it.where))) } }

    companion object {
        const val STARTS = 20

        fun of(o: JSONObject): PaceDay = PaceDay(longs(o.optJSONArray("cold")), longs(o.optJSONArray("warm")),
            o.optLong("frames"), o.optLong("slow"), o.optLong("frozen"), o.optLong("touches"), o.optLong("late"),
            o.optLong("worstTouch"), o.optInt("freezes"),
            o.optJSONObject("worst")?.let { w ->
                val places = w.optJSONArray("where") ?: JSONArray()
                Freeze(w.optLong("ms"), List(places.length()) { places.optString(it) })
            }, o.optInt("lowMemory"), PhoneUse.of(o.optJSONObject("use")))

        private fun longs(all: JSONArray?): List<Long> = all?.let { a -> List(a.length()) { a.optLong(it) } }.orEmpty()
    }
}

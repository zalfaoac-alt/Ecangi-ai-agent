package org.ecangi.agent.iaaa.overnight

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.json.JSONObject
import java.time.Instant

/**
 * The owner's "work now despite conditions" for night work. It lifts only the two scheduling conditions (plugged in,
 * unmetered network) and the night's clock; everything else still holds: Stop, the module switch, the owner's budget,
 * authorization before every model call, read-only tools. The session is short ([OvernightPolicy.MANUAL_MINUTES]) and
 * small ([OvernightPolicy.MANUAL_MAX_STEPS] steps), and it ends if the battery runs low while unplugged. The owner is
 * shown battery, network and cost first through [CHECK]; only [RUN], which needs his approval, starts it.
 */
object OvernightManual {
    const val CHECK = "overnight_run_now_check"
    const val RUN = "overnight_run_now"
    const val NOTHING_QUEUED = "NOTHING_QUEUED"
    const val NO_NETWORK = "NO_NETWORK"
    const val MIN_BATTERY_PERCENT = 20
    private const val FULL = 100

    /** [spendMicros] is today's metered total (null when unknown); [peak] is DeepSeek's higher-price hour. */
    data class Facts(
        val battery: Int?,
        val charging: Boolean,
        val wifi: Boolean,
        val connected: Boolean,
        val spendMicros: Long?,
        val peak: Boolean,
        val queued: Int,
    )

    /** Pure: why a manual run cannot start, or null. */
    fun refusal(facts: Facts): String? = when {
        facts.queued == 0 -> NOTHING_QUEUED
        !facts.connected -> NO_NETWORK
        tooLow(facts.battery, facts.charging) -> OvernightPolicy.BATTERY_LOW
        else -> null
    }

    /** Pure: an unplugged phone below [MIN_BATTERY_PERCENT] does not start or continue a manual run. */
    fun tooLow(battery: Int?, charging: Boolean): Boolean =
        !charging && battery != null && battery < MIN_BATTERY_PERCENT

    /** The facts the owner is shown before he decides (battery, network, today's cost, price hour, steps). */
    fun report(facts: Facts): String {
        val json = JSONObject().put("success", true).put("battery_percent", facts.battery ?: JSONObject.NULL)
            .put("charging", facts.charging).put("network", network(facts))
            .put("spent_today_usd", facts.spendMicros?.let { it / MICROS_PER_DOLLAR } ?: JSONObject.NULL)
            .put("peak_price_hour", facts.peak).put("queued_tasks", facts.queued)
            .put("max_steps", OvernightPolicy.MANUAL_MAX_STEPS).put("max_minutes", OvernightPolicy.MANUAL_MINUTES)
        refusal(facts)?.let { json.put("cannot_start", it) }
        return json.put("note", "Tell the owner in his language: battery, network and today's cost; a manual run " +
            "stays inside his budget, reads only, stops at once on Stop, and ends if the battery drops below " +
            "$MIN_BATTERY_PERCENT% unplugged. Call $RUN only after he says yes.").toString()
    }

    /** The owner approved a manual run (CONFIRM tier): refused for the reasons in [refusal], else started now. */
    fun start(facts: Facts, wakeNow: () -> Unit): String {
        val why = refusal(facts)
        if (why != null) return OvernightModule.refusal(why, "A manual run cannot start now: $why.")
        wakeNow()
        return JSONObject().put("success", true).put("started", true).put("max_steps", OvernightPolicy.MANUAL_MAX_STEPS)
            .put("max_minutes", OvernightPolicy.MANUAL_MINUTES).put("note", "Tell the owner in his language: it " +
                "started now and stays inside his budget; he gets the brief when it ends; Stop ends it at once.")
            .toString()
    }

    private fun network(facts: Facts) = when {
        !facts.connected -> "none"
        facts.wifi -> "wifi"
        else -> "mobile_data"
    }

    private const val MICROS_PER_DOLLAR = 1_000_000.0

    fun facts(context: Context, queued: Int, now: Instant = Instant.now()): Facts {
        val app = context.applicationContext
        val battery = app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, FULL) ?: FULL
        val plugged = (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        val manager = app.getSystemService(ConnectivityManager::class.java)
        val caps = manager?.getNetworkCapabilities(manager.activeNetwork)
        val spent = SpendMeter.Store(app).status(org.ecangi.agent.iaaa.ModelProviderFactory.PRIMARY_PROVIDER_ID)
            .takeUnless { it.unknownToday }?.day
        return Facts(
            battery = if (level < 0 || scale <= 0) null else level * FULL / scale,
            charging = plugged,
            wifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true,
            connected = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true,
            spendMicros = spent,
            peak = SpendMeter.isPeak(now),
            queued = queued,
        )
    }

    fun batteryTooLow(context: Context): Boolean = facts(context, 0).let { tooLow(it.battery, it.charging) }
}

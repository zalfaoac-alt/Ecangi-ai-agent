package org.ecangi.agent.iaaa.provider

import android.content.Context
import org.ecangi.agent.GroqKeyStore
import org.ecangi.agent.iaaa.ModelProviderFactory
import java.security.MessageDigest

private const val BYTE_MASK = 255

/** Preferences are device-bound as with the existing backup model; credentials live in encrypted records. */
internal class FreeProviderPolicy(internal val prefs: android.content.SharedPreferences,
                                  private val identity: () -> String) {
    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences("eagle_backup_model", Context.MODE_PRIVATE),
        { paidIdentity(context) })
    val generation get() = prefs.getLong("free_first_generation", 0L)
    /** Free services before the paid one: no choice of the button any more, kept for what was built on it. */
    val enabled: Boolean get() = mode == ProviderMode.FREE_FIRST
    /** Until he chooses, his decision of 25 December 2026: the paid primary leads, whatever was set before. */
    val mode: ProviderMode get() {
        val saved = try { prefs.getString(MODE, "") } catch (_: ClassCastException) { return ProviderMode.FREE_ONLY }
        return if (saved.isNullOrEmpty()) ProviderMode.AUTO
        else ProviderMode.entries.firstOrNull { it.name == saved } ?: ProviderMode.FREE_ONLY
    }
    /** Free services may be asked at all. */
    val freeUsable: Boolean get() = mode != ProviderMode.PAID_ONLY

    /** From the next message on. A message in work does not go on with free services under the old choice. */
    fun choose(mode: ProviderMode): Unit = synchronized(lock) {
        if (this.mode != mode) check(prefs.edit().putString(MODE, mode.name).putBoolean("free_first", false)
            .putLong("free_first_generation", generation + 1).commit())
        PrimaryRest.shared.over()
        changes.value += 1
    }
    val paidAllowed: Boolean get() = prefs.getString("free_paid_identity", "")?.let {
        it.isNotBlank() && it == paidIdentity()
    } == true

    fun enable(on: Boolean) = synchronized(lock) {
        if (enabled != on) check(prefs.edit().putBoolean("free_first", on)
            .putString(MODE, if (on) ProviderMode.FREE_FIRST.name else "")
            .putLong("free_first_generation", generation + 1).commit())
    }

    fun allowPaid(on: Boolean) = synchronized(lock) {
        val value = if (on) paidIdentity() else ""
        check(!on || value.isNotBlank())
        if (prefs.getString("free_paid_identity", "") != value)
            check(prefs.edit().putString("free_paid_identity", value)
                .putLong("free_first_generation", generation + 1).commit())
    }
    internal fun paidIdentity(): String = identity()

    companion object {
      private const val MODE = "provider_mode"
      private val lock = Any()
      /** For the screens that show the choice. */
      val changes = kotlinx.coroutines.flow.MutableStateFlow(0)
      /** Consent cannot silently move to a different configured primary or changed key. */
      private fun paidIdentity(context: Context): String {
        val identity = ModelProviderFactory.primaryId(context)
        if (identity != ModelProviderFactory.PRIMARY_PROVIDER_ID) return configuredIdentity(context)
        val key = runCatching { GroqKeyStore(context, "deepseek").read() }.getOrDefault("")
        return if (key.isBlank()) "" else identity + ":" + MessageDigest.getInstance("SHA-256")
            .digest(key.toByteArray()).joinToString("") { "%02x".format(it.toInt() and BYTE_MASK) }
      }

      private fun configuredIdentity(context: Context): String {
          val store = BackupModel.Store(context)
          val model = store.read() ?: return ""
          val secret = store.key()
          return if (model.main && model.accepted(secret))
              model.fingerprint(secret) + ":" + model.prices.input + ":" + model.prices.output else ""
      }
    }
}

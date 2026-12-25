package org.ecangi.agent.iaaa.provider

import android.content.Context
import org.ecangi.agent.GroqKeyStore
import org.json.JSONObject

private const val MAX_KEY_LENGTH = 512

/** Known free-plan endpoints; model names are owner-selectable, keys never cross slots or origins. */
internal enum class FreeProviderSlot(val label: String, val defaultModel: String, val storage: String) {
    GROQ("Groq", "openai/gpt-oss-20b", "free_model_groq"),
    CLOUDFLARE("Cloudflare", "@cf/google/gemma-4-26b-a4b-it", "free_model_cloudflare"),
    OPEN_ROUTER("OpenRouter", "", "free_model_openrouter"),
    GEMINI("Gemini", "", "free_model_gemini");

    // An account's advertised free quota is not a request-level guarantee: it can change to paid.
    // Only OpenRouter's named :free variant plus zero-price request filters has a documented wire contract.
    val zeroPriceRequestSupported: Boolean get() = this == OPEN_ROUTER

    fun endpoint(account: String = ""): String? = when (this) {
        GROQ -> "https://api.groq.com/openai/v1"
        CLOUDFLARE -> account.trim().takeIf { it.matches(Regex("[a-fA-F0-9]{32}")) }
            ?.lowercase(java.util.Locale.ROOT)?.let { "https://api.cloudflare.com/client/v4/accounts/$it/ai/v1" }
        OPEN_ROUTER -> "https://openrouter.ai/api/v1"
        GEMINI -> "https://generativelanguage.googleapis.com/v1beta/openai"
    }

    fun valid(model: BackupModel): Boolean {
        val address = if (this == CLOUDFLARE) endpoint(model.baseUrl.substringAfter("/accounts/", "").substringBefore(
            '/'))
            else endpoint()
        return address != null && model.baseUrl == address && model.name == label &&
            model.prices == BackupModel.Prices(0.0, 0.0) && !model.first && when (this) {
                OPEN_ROUTER -> model.model.endsWith(":free") && '/' in model.model
                CLOUDFLARE -> model.model.startsWith("@cf/")
                GEMINI -> !model.shareAll
                else -> true
            }
    }
}

/** Not a data class: no generated toString that could expose the credential. */
internal class FreeProviderProfile private constructor(
    val slot: FreeProviderSlot, val model: BackupModel, internal val credential: String
) {
    val eligible: Boolean get() = slot.valid(model) && model.accepted(credential)
    val eligibleForPrivateContext: Boolean get() = eligible && model.shareAll && slot.zeroPriceRequestSupported

    fun examined(result: ModelExam.Result): FreeProviderProfile =
        FreeProviderProfile(slot, model.examined(result, credential, false), credential)

    fun withPrivateConsent(approved: Boolean): FreeProviderProfile =
        FreeProviderProfile(slot, model.copy(shareAll = eligible && approved && slot != FreeProviderSlot.GEMINI),
            credential)

    internal fun record(): String = JSONObject().put("model", model.toJson()).put("key", credential).toString()

    companion object {
        internal fun draft(slot: FreeProviderSlot, account: String, name: String, key: String,
                           confirmedFreePlan: Boolean): FreeProviderProfile? {
            if (!confirmedFreePlan || !validKey(key)) return null
            return slot.endpoint(account)?.let { address ->
                BackupModel.of(slot.label, address, name, "0", "0")?.takeIf(slot::valid)?.let {
                    FreeProviderProfile(slot, it, key)
                }
            }
        }

        private fun validKey(key: String): Boolean = key.length in 1..MAX_KEY_LENGTH && key.all { it in '!'..'~' }

        internal fun decode(slot: FreeProviderSlot, text: String): FreeProviderProfile? = runCatching {
            val value = JSONObject(text)
            val key = value.getString("key")
            val model = BackupModel.fromJson(value.getString("model"))
            if (model == null || !slot.valid(model) || !validKey(key)) null
            else FreeProviderProfile(slot, model, key)
        }.getOrNull()
    }
}

/** Atomic encrypted record, configuration and secret committed together to the existing credential store. */
internal class FreeProviderProfiles(private val records: Records) {
    interface Records {
        fun read(slot: FreeProviderSlot): String
        fun write(slot: FreeProviderSlot, record: String)
        fun remove(slot: FreeProviderSlot)
    }

    constructor(context: Context) : this(object : Records {
        override fun read(slot: FreeProviderSlot): String = GroqKeyStore(context, slot.storage).read()
        override fun write(slot: FreeProviderSlot, record: String) = GroqKeyStore(context, slot.storage).save(record)
        override fun remove(slot: FreeProviderSlot) = GroqKeyStore(context, slot.storage).clear()
    })

    fun read(slot: FreeProviderSlot): FreeProviderProfile? =
        runCatching { FreeProviderProfile.decode(slot, records.read(slot)) }.getOrNull()

    fun save(profile: FreeProviderProfile) {
        require(profile.eligible)
        records.write(profile.slot, profile.record())
    }

    fun current(profile: FreeProviderProfile): Boolean =
        read(profile.slot)?.record() == profile.record()

    fun remove(slot: FreeProviderSlot) = records.remove(slot)
}

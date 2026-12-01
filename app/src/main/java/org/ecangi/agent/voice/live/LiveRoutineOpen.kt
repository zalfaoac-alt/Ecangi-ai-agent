package org.ecangi.agent.voice.live

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.ecangi.agent.iaaa.screen.AppLauncher
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.json.JSONObject

/**
 * Session-scoped convenience, NOT voice authentication. Only an exact, recent,
 * single allowlisted open-app intent matching microphone transcription qualifies.
 * Every other request follows the ordinary owner confirmation path.
 */
internal class LiveRoutineOpen {
    data class Claim(val utterance: String, val aliases: List<String>)
    private var speech = ""
    private var lastAt = -1L
    @Synchronized fun input(fragment: String, now: Long) {
        if (lastAt < 0 || now - lastAt > 4000) speech = ""
        speech = (speech + fragment).take(512)
        lastAt = now
    }
    @Synchronized fun output() { speech = ""; lastAt = -1L }
    @Synchronized fun claim(question: String, now: Long): Claim? {
        val utterance = speech
        val fresh = lastAt >= 0 && now - lastAt in 0..12000
        output() // one use, even on mismatch
        if (!fresh) return null
        val observed = target(utterance) ?: return null
        if (observed != target(question)) return null
        return Claim(utterance, observed)
    }
    companion object {
        private val groups = listOf(
            listOf("الالة الحاسبة", "الحاسبة", "calculator", "calculatrice"),
            listOf("الصور", "معرض الصور", "المعرض", "photos", "gallery", "galerie"),
            listOf("الساعة", "clock", "horloge"),
            listOf("الطقس", "weather", "meteo"),
            listOf("الخرائط", "maps", "google maps")
        )
        private fun normalized(s: String): String = s.lowercase()
            .replace(Regex("[\\u064B-\\u065F\\u0670]"), "")
            .replace(Regex("[أإآ]"), "ا").replace('ى', 'ي')
            .replace(Regex("[.!؟?،,]+$"), "").trim().replace(Regex("\\s+"), " ")
        private fun target(s: String): List<String>? {
            val command = normalized(s.trim())
            val match = Regex("^(?:(?:يا )?(?:ايجل|ايغل|eagle) )?(?:افتح(?:لي|ي)?|open|launch|ouvre) (?:لي )?(?:تطبيق |the app |the )?(.+?)(?: الان| هلأ| هلق| now)?$").matchEntire(command)
                ?: return null
            return groups.firstOrNull { aliases -> aliases.any { normalized(it) == match.groupValues[1] } }
        }

        /** Use only Eagle's existing enabled, guarded open_app tool. Never send its screen data to Gemini. */
        suspend fun execute(context: Context, claim: Claim): String = withContext(Dispatchers.IO) {
            val denied = "لم أتمكن من فتح التطبيق. يمكنك متابعة المحادثة."
            if (ScreenPolicy.stopped.get()) return@withContext denied
            val registry = ModuleRegistry.forApp(context)
            val bound = registry.enabledTools().firstOrNull {
                it.tool.definition.name == "open_app" && it.permission == ToolPermission.READ_ONLY
            } ?: return@withContext denied
            val app = claim.aliases.firstNotNullOfOrNull { AppLauncher.find(context, it) } ?: return@withContext denied
            if (ScreenPolicy.isBlockedPackage(app.first) || ScreenPolicy.isBlockedPackage(app.second)) return@withContext denied
            if (!registry.isEnabled(bound.moduleId) || ScreenPolicy.stopped.get()) return@withContext denied
            val output = withContext(PhoneIntents.Owner(claim.utterance)) {
                bound.tool.execute(JSONObject().put("name", app.first))
            }
            val ok = runCatching { JSONObject(output).optBoolean("ok", false) }.getOrDefault(false)
            registry.recordToolAction(bound.moduleId, ok)
            if (ok) "أرسل Eagle طلب فتح التطبيق إلى النظام. يمكنك متابعة المحادثة." else denied
        }
    }
}

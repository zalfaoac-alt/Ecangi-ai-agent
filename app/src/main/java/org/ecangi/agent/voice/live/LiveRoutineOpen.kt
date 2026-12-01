package org.ecangi.agent.voice.live

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.phone.PhoneIntents
import android.content.Intent
import org.ecangi.agent.iaaa.screen.EagleAccessibilityService
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.json.JSONObject

/**
 * Session-scoped convenience, NOT voice authentication. Only an exact, recent,
 * single allowlisted open-app intent in an owner-started voice session qualifies.
 * A recent transcript must agree; an as-yet missing transcript need not precede the function call.
 * Every other request follows the ordinary owner confirmation path.
 */
internal class LiveRoutineOpen {
    data class Claim(val utterance: String, val aliases: List<String>)
    private var speech = ""
    private var lastAt = -1L
    private var lastClaimAt = -1L
    private var lastClaim: List<String>? = null
    @Synchronized fun input(fragment: String, now: Long) {
        if (lastAt < 0 || now - lastAt > 4000) speech = ""
        speech = (speech + fragment).take(512)
        lastAt = now
    }
    @Synchronized fun output() { speech = ""; lastAt = -1L }
    @Synchronized fun claim(question: String, now: Long, allowUnordered: Boolean = false): Claim? {
        val utterance = speech
        val fresh = lastAt >= 0 && now - lastAt in 0..12000
        val missing = lastAt < 0
        output() // one use, even on mismatch
        val requested = target(question) ?: return null
        if (fresh && target(utterance) != requested) return null
        if (!fresh && !(allowUnordered && missing)) return null
        // A second call for the same target without fresh input is not a new owner command.
        if (!fresh && lastClaim == requested && now - lastClaimAt in 0..5000) return null
        lastClaim = requested
        lastClaimAt = now
        return Claim(if (fresh) utterance else question, requested)
    }
    companion object {
        private val groups = listOf(
            listOf("الآلة الحاسبة", "آلة حاسبة", "الحاسبة", "حاسبة", "calculator", "calculatrice"),
            listOf("الصور", "صور", "معرض الصور", "المعرض", "معرض", "الألبوم", "ألبوم الصور", "photos", "gallery", "galerie"),
            listOf("الساعة", "ساعة", "clock", "horloge"),
            listOf("الطقس", "طقس", "weather", "meteo", "météo"),
            listOf("الخرائط", "خرائط", "خرائط جوجل", "خرائط غوغل", "maps", "google maps")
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

        // Exact normalized labels only. Refuse ambiguity instead of opening a similarly named app.
        internal fun resolve(apps: List<Pair<String, String>>, aliases: List<String>): Pair<String, String>? {
            val wanted = aliases.map(::normalized).toSet()
            return apps.filter { normalized(it.first) in wanted }.distinctBy { it.second }.singleOrNull()
        }

        /** Use only Eagle's existing enabled, guarded open_app tool. Never send its screen data to Gemini. */
        suspend fun execute(context: Context, claim: Claim): String? = withContext(Dispatchers.IO) {
            val denied = "لم يتم التحقق من فتح التطبيق. يمكنك متابعة المحادثة."
            if (ScreenPolicy.stopped.get()) return@withContext denied
            val registry = ModuleRegistry.forApp(context)
            val bound = registry.enabledTools().firstOrNull {
                it.tool.definition.name == "open_app" && it.permission == ToolPermission.READ_ONLY
            } ?: return@withContext null // no dispatch: fall back to the confirmed Eagle path
            val service = EagleAccessibilityService.instance ?: return@withContext null
            val pm = context.packageManager
            val apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                .map { it.loadLabel(pm).toString() to it.activityInfo.packageName }
            val app = resolve(apps, claim.aliases) ?: return@withContext null
            if (ScreenPolicy.isBlockedPackage(app.first) || ScreenPolicy.isBlockedPackage(app.second)) return@withContext denied
            if (!registry.isEnabled(bound.moduleId) || ScreenPolicy.stopped.get()) return@withContext denied
            android.util.Log.i("EagleLive", "OPEN_DISPATCH")
            val output = withContext(PhoneIntents.Owner(claim.utterance)) {
                bound.tool.execute(JSONObject().put("name", app.first))
            }
            val ok = runCatching {
                val result = JSONObject(output)
                result.optBoolean("ok", false) && result.optString("app") == app.second &&
                    service.currentPackage == app.second
            }.getOrDefault(false)
            registry.recordToolAction(bound.moduleId, ok)
            android.util.Log.i("EagleLive", if (ok) "OPEN_VERIFIED" else "OPEN_NOT_VERIFIED")
            // Never repeat an attempted launch on an uncertain result.
            if (ok) "فتح Eagle التطبيق. يمكنك متابعة المحادثة." else denied
        }
    }
}

package org.ecangi.agent.iaaa.creative

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The owner-facing text of an outcome, in Arabic, French or English. It shows only what the engine actually knows:
 * the sources it retrieved, what is confirmed and what is a hypothesis, what failed, the completion state, which
 * providers took part, and the measured number of calls. No made-up percentages, no invented stages.
 */
object InsightRender {
    private class Words(
        val complete: String, val partial: String, val none: String, val stopped: String, val direct: String, val quick: String,
        val why: String, val evidence: String, val first: String, val risk: String, val hypothesis: String,
        val sources: String, val limits: String, val providers: String, val usage: String, val retrieved: String,
        val classes: Map<PriorArt, String>, val supports: String, val contradicts: String, val neutral: String,
        val fact: String, val notFoundNote: String, val unverified: String
    )

    private val AR = Words(
        "اكتمل: ثلاث أفكار مؤهلة", "جزئي: أقل من ثلاث أفكار مؤهلة، دون حشو", "لم تجتز أي فكرة كل الفحوص", "أوقفتَ الطلب: لا استدعاءات إضافية",
        "سؤال مباشر: لا حاجة لتحليل كامل", "إجابة سريعة: الأفكار فرضيات لم تُفحص بمصادر خارجية",
        "لماذا أغفلها الآخرون", "الأدلة", "الخطوة الأولى", "أكبر خطر", "فرضية",
        "المصادر", "الحدود", "المزودون الذين شاركوا", "الاستدعاءات المقاسة", "جُلب في",
        mapOf(PriorArt.COMMON to "شائعة", PriorArt.ESTABLISHED to "معروفة في المجال نفسه",
            PriorArt.CROSS_DOMAIN_TRANSFER to "نقل من مجال آخر", PriorArt.NOT_FOUND_IN_SEARCH_SCOPE to "لم أجدها في نطاق البحث",
            PriorArt.INSUFFICIENT_SEARCH to "بحث غير كافٍ"),
        "يدعم", "يناقض", "محايد", "حقيقة مؤكدة", "عدم العثور عليها في هذا البحث لا يعني أنها غير موجودة في العالم", "لم يُتحقق"
    )
    private val EN = Words(
        "Complete: three qualified ideas", "Partial: fewer than three qualified ideas, not padded", "No idea passed every check",
        "You stopped the request: no further calls", "Direct question: no full analysis needed",
        "Quick answer: ideas are hypotheses, not checked against outside sources",
        "Why others missed it", "Evidence", "First step", "Biggest risk", "hypothesis",
        "Sources", "Limits", "Providers that took part", "Measured calls", "retrieved at",
        mapOf(PriorArt.COMMON to "common", PriorArt.ESTABLISHED to "established in the same field",
            PriorArt.CROSS_DOMAIN_TRANSFER to "transfer from another field", PriorArt.NOT_FOUND_IN_SEARCH_SCOPE to "not found in the search scope",
            PriorArt.INSUFFICIENT_SEARCH to "search insufficient"),
        "supports", "contradicts", "neutral", "confirmed fact", "Not finding it in this search does not mean it exists nowhere", "not verified"
    )
    private val FR = Words(
        "Complet : trois idées qualifiées", "Partiel : moins de trois idées qualifiées, sans remplissage", "Aucune idée n'a passé tous les contrôles",
        "Vous avez arrêté la demande : plus aucun appel", "Question directe : pas d'analyse complète nécessaire",
        "Réponse rapide : les idées sont des hypothèses, non vérifiées par des sources externes",
        "Pourquoi les autres l'ont négligée", "Preuves", "Première étape", "Plus grand risque", "hypothèse",
        "Sources", "Limites", "Fournisseurs ayant participé", "Appels mesurés", "consulté à",
        mapOf(PriorArt.COMMON to "courante", PriorArt.ESTABLISHED to "établie dans le même domaine",
            PriorArt.CROSS_DOMAIN_TRANSFER to "transfert d'un autre domaine", PriorArt.NOT_FOUND_IN_SEARCH_SCOPE to "introuvable dans le périmètre de recherche",
            PriorArt.INSUFFICIENT_SEARCH to "recherche insuffisante"),
        "confirme", "contredit", "neutre", "fait confirmé", "Ne pas la trouver dans cette recherche ne prouve pas qu'elle n'existe nulle part", "non vérifié"
    )

    private fun words(lang: String) = when (lang) { "ar" -> AR; "fr" -> FR; else -> EN }

    /** Times are always English AM/PM, whatever the language (owner's rule). */
    fun time(epochMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        DateTimeFormatter.ofPattern("yyyy-MM-dd h:mm a", Locale.ENGLISH).withZone(zone).format(Instant.ofEpochMilli(epochMs))

    fun render(o: InsightOutcome, lang: String, zone: ZoneId = ZoneId.systemDefault()): String {
        val w = words(lang)
        val sb = StringBuilder()
        sb.append(when (o.status) {
            Status.DIRECT -> w.direct; Status.STOPPED -> w.stopped; Status.NONE -> w.none
            Status.PARTIAL -> if (o.quick) w.quick else w.partial; Status.COMPLETE -> w.complete
        }).append('\n')
        o.items.forEachIndexed { i, it ->
            sb.append('\n').append(i + 1).append(". ").append(it.title).append(" (").append(w.hypothesis).append("; ")
                .append(w.classes.getValue(it.priorArt)).append(")\n").append(it.mechanism).append('\n')
            if (it.whyOverlooked.isNotBlank()) sb.append(w.why).append(": ").append(it.whyOverlooked).append('\n')
            if (it.evidence.isEmpty()) sb.append(w.evidence).append(": ").append(w.unverified).append('\n')
            else {
                sb.append(w.evidence).append(":\n")
                it.evidence.forEach { e ->
                    val st = when (e.stance) { Stance.SUPPORTS -> w.supports; Stance.CONTRADICTS -> w.contradicts; Stance.NEUTRAL -> w.neutral }
                    sb.append("  - [").append(e.sourceId ?: e.contextRef).append("] ").append(st).append(": \"").append(e.quote).append("\"\n")
                }
            }
            if (it.priorArt == PriorArt.NOT_FOUND_IN_SEARCH_SCOPE) sb.append(w.notFoundNote).append(" (").append(it.searchesOk)
                .append(" / ").append(it.pagesRead).append(")\n")
            sb.append(w.first).append(": ").append(it.firstStep).append('\n').append(w.risk).append(": ").append(it.biggestRisk).append('\n')
        }
        val used = o.sources.filter { s -> o.items.any { it.evidence.any { e -> e.sourceId == s.sourceId } } }
        if (used.isNotEmpty()) {
            sb.append('\n').append(w.sources).append(":\n")
            used.forEach { s -> sb.append("  [").append(s.sourceId).append("] ").append(s.url).append(" (").append(w.retrieved).append(' ')
                .append(time(s.retrievedAtMs, zone)).append(")\n") }
        }
        if (o.limits.isNotEmpty()) { sb.append('\n').append(w.limits).append(":\n"); o.limits.forEach { sb.append("  - ").append(it).append('\n') } }
        val ok = o.providers.filter { it.status == "OK" }.map { it.providerId }
        val failed = o.providers.filter { it.status != "OK" }
        if (o.providers.isNotEmpty()) {
            sb.append('\n').append(w.providers).append(": ").append(if (ok.isEmpty()) "-" else ok.joinToString(", ")).append('\n')
            failed.forEach { sb.append("  - ").append(it.providerId).append(": ").append(it.status).append('\n') }
        }
        sb.append(w.usage).append(": ").append(o.usage.providerCalls).append(" / ").append(o.usage.reasonerCalls).append(" / ")
            .append(o.usage.searches).append(" / ").append(o.usage.pageReads).append('\n')
        return sb.toString().trim()
    }
}

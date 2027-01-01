package org.ecangi.agent.cleanv2.components

import android.content.res.Configuration
import org.ecangi.agent.iaaa.ActionTitles
import org.ecangi.agent.iaaa.learning.LearningIds
import org.ecangi.agent.iaaa.learning.Progress
import org.ecangi.agent.iaaa.learning.Suggestion
import org.ecangi.agent.iaaa.learning.SuggestionKind
import org.ecangi.agent.iaaa.learning.Trend

/** Every word of the learning screen, in the language of the app (Arabic, French, otherwise English). */
internal class LearningText(private val lang: String) {
    private fun say(ar: String, fr: String, en: String) = when (lang) {
        "ar" -> ar
        "fr" -> fr
        else -> en
    }

    val open = say("ماذا تعلّم إيجل؟", "Ce qu’Eagle a appris", "What Eagle learned")
    val title = say("التعلم المتقدم", "Apprentissage avancé", "Advanced Learning")
    val suggestions = say("اقتراحات تنتظر قرارك", "Suggestions à décider", "Suggestions for you to decide")
    val noSuggestions = say("لا اقتراحات بعد. يقترح إيجل قاعدة فقط حين يتكرر النمط في أيام مختلفة.",
        "Aucune suggestion. Eagle propose une règle seulement si le constat se répète sur plusieurs jours.",
        "No suggestions yet. Eagle suggests a rule only when a pattern repeats on different days.")
    val guesses = say("تفضيلات استنتجها ولم تؤكّدها", "Préférences déduites, non confirmées",
        "Preferences Eagle guessed, not confirmed")
    val rules = say("القواعد المعمول بها", "Règles en vigueur", "Rules in force")
    val noRules = say("لا قواعد بعد.", "Aucune règle.", "No rules yet.")
    val approve = say("موافق", "Approuver", "Approve")
    val reject = say("رفض", "Refuser", "Reject")
    val confirm = say("نعم، هذا صحيح", "Oui, c’est exact", "Yes, that is right")
    val drop = say("إلغاء", "Retirer", "Drop")
    val close = say("إغلاق", "Fermer", "Close")
    val clear = say("مسح عدّادات التجربة", "Effacer les compteurs", "Clear the counts")
    val clearAsk = say("مسح كل العدّادات؟ تبقى قواعدك وقراراتك، ويبدأ العدّ من جديد.",
        "Effacer tous les compteurs ? Vos règles et décisions restent ; le comptage repart de zéro.",
        "Clear every count? Your rules and decisions stay; counting starts again.")
    val cancel = say("تراجع", "Annuler", "Cancel")
    val failed = say("تعذّر إتمام العملية. لم يتغيّر شيء مؤكَّد، حدّث الشاشة وحاول من جديد.",
        "Opération non confirmée. Rouvrez l’écran et réessayez.",
        "This could not be confirmed. Reopen the screen and try again.")
    val stale = say("تغيّر الدليل، فلم يعد هذا الاقتراح قائماً.", "Les données ont changé : suggestion caduque.",
        "The evidence changed, so this suggestion no longer holds.")
    val safety = say("القواعد تغيّر أسلوب العمل فقط. الموافقات والخطوط الحمراء والإيقاف لا تتغيّر أبداً.",
        "Les règles changent seulement la manière de travailler, jamais les autorisations ni l’arrêt.",
        "Rules change only how Eagle works. Approvals, red lines and Stop never change.")

    fun refused(n: Int) = say("إعادة عرض الاقتراحات المرفوضة ($n)", "Revoir les suggestions refusées ($n)",
        "Show refused suggestions again ($n)")

    fun requests(n: Int) = say("طلبات تعلّم منها: $n", "Demandes observées : $n", "Requests learned from: $n")

    /** The measured trend, or a plain statement that there is no clear one. Never a guess. */
    fun progress(p: Progress): String = when (p.trend) {
        Trend.NOT_ENOUGH -> say("لا بيانات كافية بعد لقياس التحسّن.", "Pas encore assez de données.",
            "Not enough data yet to measure improvement.")
        Trend.NO_CLEAR_CHANGE -> say("لا تغيّر واضح في نجاح الأدوات خلال آخر أسبوعين.",
            "Pas de changement net dans la réussite des outils sur deux semaines.",
            "No clear change in how often tools work over the last two weeks.")
        Trend.BETTER -> say("تحسّن نجاح الأدوات نحو ${points(p)} نقاط مئوية في آخر أسبوعين.",
            "La réussite des outils a gagné environ ${points(p)} points en deux semaines.",
            "Tools work more often: about ${points(p)} points up in two weeks.")
        Trend.WORSE -> say("تراجع نجاح الأدوات نحو ${points(p)} نقاط مئوية في آخر أسبوعين.",
            "La réussite des outils a perdu environ ${points(p)} points en deux semaines.",
            "Tools work less often: about ${points(p)} points down in two weeks.")
    }

    private fun points(p: Progress) = Math.round(kotlin.math.abs(p.change ?: 0.0) * HUNDRED)

    /** A rule he approved here, in his language; any other lesson keeps its stored wording. */
    fun rule(origin: String?, stored: String): String {
        val name = subject(origin.orEmpty().substringAfter(':'))
        return when (origin?.let(LearningIds::kind)) {
            SuggestionKind.DECLINED -> say("لا يقترح «$name» من تلقاء نفسه؛ ينفّذه حين تطلبه أنت.",
                "Ne propose pas « $name » de lui-même ; le fait quand vous le demandez.",
                "Does not propose “$name” on its own; does it when you ask.")
            SuggestionKind.WEAK_ROUTE -> say("يجرّب بديلاً عن «$name» أولاً، ويخبرك إن فشل.",
                "Essaie d’abord une autre voie que « $name » et signale tout échec.",
                "Tries another way before “$name”, and tells you if it fails.")
            SuggestionKind.WORK_TIME -> say("يقترح فترة «$name» لما ليس مستعجلاً.",
                "Propose le moment « $name » pour ce qui n’est pas urgent.",
                "Suggests the $name for things that are not urgent.")
            else -> stored
        }
    }

    fun suggestion(s: Suggestion): String {
        val name = subject(s.subject)
        return when (s.kind) {
            SuggestionKind.DECLINED -> say(
                "رفضتَ «$name» ${s.count} من ${s.total}. هل أتوقف عن اقتراحه إلا إذا طلبتَه أنت؟",
                "Vous avez refusé « $name » ${s.count} fois sur ${s.total}. Ne plus le proposer sans demande ?",
                "You declined “$name” ${s.count} of ${s.total} times. Stop proposing it unless you ask?")
            SuggestionKind.WEAK_ROUTE -> say(
                "فشل «$name» ${s.count} من ${s.total}. هل أجرّب بديلاً عنه أولاً؟",
                "« $name » a échoué ${s.count} fois sur ${s.total}. Essayer d’abord une autre voie ?",
                "“$name” failed ${s.count} of ${s.total} times. Try another way first?")
            SuggestionKind.WORK_TIME -> say(
                "في ${s.count} من ${s.total} يوماً عملتَ معي غالباً في «$name». هل أعتمدها لغير المستعجل؟",
                "${s.count} jours sur ${s.total}, surtout : « $name ». Préférer ce moment pour le non urgent ?",
                "On ${s.count} of ${s.total} days you mostly worked in the $name. Prefer it for non-urgent things?")
            SuggestionKind.RETIRE -> say(
                "القاعدة عن «$name» لم تعد تطابق الواقع (${s.count} من ${s.total}). هل ألغيها؟",
                "La règle sur « $name » ne correspond plus (${s.count} sur ${s.total}). La retirer ?",
                "The rule about “$name” no longer matches (${s.count} of ${s.total}). Drop it?")
        }
    }

    /** The tool or part of the day in his language; an unlisted tool keeps its own name rather than a wrong one. */
    fun subject(name: String): String = when (name.lowercase()) {
        "morning" -> say("الصباح", "matin", "morning")
        "afternoon" -> say("بعد الظهر", "après-midi", "afternoon")
        "evening" -> say("المساء", "soir", "evening")
        "night" -> say("الليل", "nuit", "night")
        "web_search" -> say("البحث في الويب", "Recherche web", "Web search")
        "read_web_page" -> say("قراءة صفحة ويب", "Lire une page web", "Read a web page")
        "read_document" -> say("قراءة مستند", "Lire un document", "Read a document")
        "screen_read" -> say("قراءة الشاشة", "Lire l’écran", "Read the screen")
        else -> ActionTitles.of(name, lang) ?: name
    }

    companion object {
        private const val HUNDRED = 100
        fun of(c: Configuration) = LearningText(c.locales[0].language)
    }
}

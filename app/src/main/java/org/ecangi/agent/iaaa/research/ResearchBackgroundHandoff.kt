package org.ecangi.agent.iaaa.research

import android.content.Context
import kotlinx.coroutines.CancellationException
import org.ecangi.agent.iaaa.ActionPolicy
import org.ecangi.agent.iaaa.AgentAnswer
import org.ecangi.agent.iaaa.BackgroundTaskController
import org.ecangi.agent.iaaa.createResearch
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.ToolLimitEnding
import org.ecangi.agent.iaaa.cite.SemanticSupport
import org.ecangi.agent.iaaa.deepmemory.ChatProject
import org.ecangi.agent.iaaa.execution.StepVerifier
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.coroutineContext

/** Only a native durable receipt may tell the owner that research will continue after the turn. */
internal object ResearchBackgroundHandoff {
    suspend fun forTurn(context: Context, prompt: String, temporary: Boolean): (suspend (String, String) -> AgentAnswer?)? {
        val turn = SemanticSupport.TURN.get()
        if (temporary || ActionPolicy.userQuestion(prompt) != prompt || turn == null) return null
        val project = coroutineContext[ChatProject]?.name
        return { question, subject ->
            try {
                val token = ResearchBackgroundAuthority.token(context)
                val permitted = ResearchBackgroundAuthority.current(context, token)
                // A request that cannot be kept (too long, for one) is researched now, in the chat.
                val spec = runCatching { ResearchTaskSpec(turn, question, project, token, subject) }.getOrNull()
                if (spec == null || question != prompt || !permitted()) null else {
                    respond(question, BackgroundTaskController(context).createResearch(spec, permitted))
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { respond(question, null) }
        }
    }

    internal fun respond(question: String, receipt: ResearchScheduleReceipt?): AgentAnswer {
        val queued = receipt?.scheduled == true
        val words = when (ToolLimitEnding.languageOf(question)) {
            "ar" -> if (queued) "حُفظ طلب البحث العميق وجُدول في المهام الخلفية. التقرير سيظهر هناك عند انتهاء البحث، مع بيان ما لم يُتحقق منه."
                else "لم يتأكد تشغيل البحث الخلفي. راجع المهام الخلفية قبل إعادة الطلب."
            "fr" -> if (queued) "La recherche approfondie est enregistrée et planifiée en arrière-plan. Le rapport indiquera les limites."
                else "Le lancement de la recherche n’est pas confirmé. Consultez les tâches avant de relancer."
            else -> if (queued) "Deep research is saved and scheduled in Background Tasks. The report will include any verification limits."
                else "Background research scheduling is unconfirmed. Check Background Tasks before retrying."
        }
        val output = JSONObject().put("taskId", receipt?.taskId ?: JSONObject.NULL)
            .put("scheduled", queued).put("researchCompleted", false)
        val verdict = StepVerifier.Verdict(if (queued) StepVerifier.Status.VERIFIED else StepVerifier.Status.UNCONFIRMED,
            "Research scheduling only; no completed report claimed")
        val record = ToolExecutionRecord("native-research:" + (receipt?.taskId ?: "unconfirmed"),
            "background_research", queued, output.toString(), actionVerdict = verdict, actionReportRendered = true)
        return AgentAnswer(JSONObject().put("mode", "chat").put("answer", words).put("citations", JSONArray())
            .toString(), listOf(record), 0, lastCallUsed = true)
    }
}

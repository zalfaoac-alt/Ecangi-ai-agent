package org.ecangi.agent.iaaa.research

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import org.ecangi.agent.cleanv2.ChatTurn
import org.ecangi.agent.iaaa.AgentAnswer
import org.ecangi.agent.iaaa.AnswerSourceFlow
import org.ecangi.agent.iaaa.AuthorizedNativeDispatch
import org.ecangi.agent.iaaa.BackgroundTaskStore
import org.ecangi.agent.iaaa.DenyAllAuthorizations
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ProviderFailure
import org.ecangi.agent.iaaa.RunPolicy
import org.ecangi.agent.iaaa.ToolLimitEnding
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.cite.SemanticSupport
import org.ecangi.agent.iaaa.cognitive.DeepThinking
import org.ecangi.agent.iaaa.deepmemory.ChatProject
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.ecangi.agent.iaaa.progress.LoggedWatch
import org.ecangi.agent.iaaa.progress.WorkLog
import org.ecangi.agent.iaaa.progress.WorkWatch
import org.ecangi.agent.iaaa.requireDispatchAuthority
import java.io.File

/** Uses exactly the public-read engine and native authorization path, now with a sealed replay adapter. */
internal class ResearchTaskExecutor(private val provider: LLMProvider, private val tools: List<NativeTool>,
                                    private val log: WorkLog? = null,
                                    /** What the library already holds on a question. */
                                    private val earlier: (String) -> String = { "" },
                                    /** Everything it read, with the report, for the library. */
                                    private val keep: (AgentAnswer, ResearchTaskReport) -> Unit = { _, _ -> }) {
    private companion object {
        /** Independent pages, searches and questions of one research that may be under way together. */
        const val LANES = 4
    }

    suspend fun execute(task: BackgroundTaskStore.Task, journalFile: File, owns: () -> Boolean): ResearchTaskReport {
        val spec = requireNotNull(task.research)
        require(task.steps.single().instruction == spec.question)
        val registered = tools.associateBy { it.definition.name }
        require(registered.size == tools.size && registered.keys == setOf("web_search", "read_web_page", "arithmetic"))
        val cursor = BackgroundResearchJournal(journalFile, task.id, ResearchTaskSpec.JOURNAL_VERSION, owns).cursor()
        val replay = BackgroundResearchReplay(cursor)
        val policy = RunPolicy(spec.question)
        val native = AuthorizedNativeDispatch({ registered }, { name ->
            if (name in registered) ToolPermission.READ_ONLY else ToolPermission.FORBIDDEN
        }, DenyAllAuthorizations(), null)
        val route = DeepThinking().apply { escalate("authorized background deep research") }
        return withContext(route + PhoneIntents.Owner(spec.question) + PhoneIntents.Unattended +
            ChatProject(spec.project) + SemanticSupport.turnElement(spec.turnId)) {
            val answer = DeepResearchEngine(replay.provider(provider), registered.getValue("web_search"),
                registered.getValue("read_web_page"), arithmetic = registered.getValue("arithmetic"),
                observationScope = task.id, lanes = LANES, watch = log?.let { LoggedWatch(it, replay::orders) } ?:
                    WorkWatch.Silent,
                library = { asked -> replay.earlier { earlier(asked) } },
                dispatch = { call ->
                    replay.dispatch(call) { request -> native.execute(request, policy, null) {} }
                        .also { policy.observe(call.name, it) }
                }).runAccepted(spec.request)
            cursor.assertExhausted()
            requireDispatchAuthority()
            val reply = ChatTurn.reply(answer, AnswerSourceFlow(), {
                ProviderFailure.message(ToolLimitEnding.languageOf(spec.question), ProviderFailure.Kind.INCOMPLETE)
            }, spec.question) {
                if (!owns()) throw CancellationException("Research lease revoked")
            }
            requireDispatchAuthority()
            val evidence = answer.researchEvidence
            val assessed = evidence?.status == DeepResearchGate.Status.COMPLETE &&
                evidence.goalAssessment?.status == ResearchGoalAssessment.Status.ASSESSED
            val verified = reply.cited?.let { it.unverifiedCount == 0 && it.validCitations.isNotEmpty() } == true
            ResearchTaskReport(reply.message.content, reply.message.verification, assessed && verified)
                .also { keep(answer, it) }
        }
    }
}

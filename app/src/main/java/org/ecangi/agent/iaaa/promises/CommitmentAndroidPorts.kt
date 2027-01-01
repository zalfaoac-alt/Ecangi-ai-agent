package org.ecangi.agent.iaaa.promises

import android.content.Context
import org.ecangi.agent.cleanv2.ChatHistoryManager
import org.ecangi.agent.iaaa.MemoryProvider
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.ecangi.agent.iaaa.ask
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.personal.PersonalModule
import org.ecangi.agent.iaaa.provider.BudgetHandover
import org.ecangi.agent.iaaa.provider.ServiceTold
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.ecangi.agent.iaaa.tools.formats.OfficeFormatAdapter
import org.ecangi.agent.iaaa.tools.formats.PdfFormatAdapter
import org.ecangi.agent.iaaa.tools.formats.TextFormatAdapter
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

/** The engine's sources on the real phone, all through the connectors, readers and permissions Eagle already has. */
internal class CommitmentAndroidPorts(
    private val context: Context, private val registry: ModuleRegistry,
    private val told: ServiceTold = ServiceTold.of(context)
) : CommitmentPorts {
    private val alerts = CommitmentAlerts(context)
    private val readers = listOf(TextFormatAdapter(), PdfFormatAdapter(), OfficeFormatAdapter())

    override fun now(): Long = System.currentTimeMillis()

    private val sources = CommitmentBudget(context, told)

    override suspend fun mail(state: CommitmentState, granted: () -> Boolean): CommitmentPorts.Mail {
        // Asked by the scan before each request, each question to the model and as it publishes.
        val lease = PromisePublication.admit(registry) { ModuleRegistry.activeOrNull() === registry && granted() }
        val reason = sources.waiting() ?: SourceOutcome.UNAVAILABLE.takeIf { lease == null }
        if (reason != null || lease == null) {
            val report = SourceReport(reason ?: SourceOutcome.UNAVAILABLE, now())
            return CommitmentPorts.Mail(emptyList(), report, state)
        }
        val boxes = CommitmentMailboxes(context, lease)
        return CommitmentMail(boxes::scan).read(state, boxes.accounts(), now(), boxes::standby)
    }

    override suspend fun chats(state: CommitmentState): CommitmentPorts.Texts {
        val reason = sources.waiting(chats = true)
        val sessions = ChatHistoryManager.loadSessions(context)
        return if (reason != null || ChatHistoryManager.unreadable)
            CommitmentPorts.Texts(emptyList(), SourceReport(reason ?: SourceOutcome.UNAVAILABLE, now()), state)
        else CommitmentChats.read(sessions, state, now())
    }

    override suspend fun files(state: CommitmentState, granted: () -> Boolean): CommitmentPorts.Texts {
        val reason = sources.waiting()
        return if (reason != null) CommitmentPorts.Texts(emptyList(), SourceReport(reason, now()), state)
        else CommitmentFiles(PickedFolders(context), { file ->
            readers.firstOrNull { it.supports(file) }?.extractText(file)
        }, org.ecangi.agent.iaaa.ScratchCopies.folder(context.cacheDir), granted).read(state, now())
    }

    override suspend fun calendar(): List<CalendarSlot>? =
        if (registry.isEnabled(PersonalModule.ID)) CommitmentCalendar(context).read(now()) else null

    override val ownWordsOnly: Boolean get() = sources.ownWordsOnly()

    override suspend fun model(prompt: String, ownWords: Boolean): String {
        if (sources.waiting(ownWords) != null) throw IOException("model not available now")
        val approved = PromiseScan.extractionProvider(ModelProviderFactory.create(context))
        val provider = if (ownWords) BudgetHandover.of(context, approved, told) else approved
        val question = JSONArray().put(JSONObject().put("role", "user").put("content", prompt))
        val turn = try {
            provider.ask(question)
        } catch (reached: SpendMeter.BudgetReached) {
            sources.full()
            throw reached
        } catch (error: IOException) {
            throw if (refused(error.message.orEmpty())) IllegalArgumentException("text refused", error) else error
        }
        val answer = turn.content.takeIf { turn.toolCalls.isEmpty() && turn.finishReason != "length" }
        return requireNotNull(answer) { "incomplete model answer" }
    }

    override suspend fun lessons(ownWords: Boolean): String = CommitmentLessons.note(
        MemoryProvider.getOrInit { File(context.filesDir, "sovereign_memory.json") }.recallAll(), ownWords)

    override fun alert(
        notices: List<CommitmentNotices.Notice>, conflicts: List<CommitmentConflicts.Conflict>
    ): Boolean = alerts.alert(notices, conflicts)

    override fun briefing(value: CommitmentBriefing): Boolean = alerts.briefing(value)
    override fun trouble(problems: Set<CommitmentHealth.Problem>): Boolean = alerts.trouble(problems)

    internal companion object {
        private val refusal = Regex("HTTP (400|413|422)")

        /** The budget of the model that will be asked: his own chosen one has its own. */
        fun account(ownModel: Boolean): String = if (ownModel) SpendMeter.BACKUP else SpendMeter.DEEPSEEK

        /** The provider works but will not take this one text; asking again and again would block the others. */
        fun refused(message: String): Boolean = refusal.containsMatchIn(message)

        /** Why nothing may be read by the model now: his phone-only mode, or his own monthly budget. */
        fun refusal(phoneOnly: Boolean, budgetReached: Boolean): SourceOutcome? = when {
            phoneOnly -> SourceOutcome.UNAVAILABLE
            budgetReached -> SourceOutcome.NO_BUDGET
            else -> null
        }
    }
}

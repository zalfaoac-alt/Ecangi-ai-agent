package org.ecangi.agent.iaaa.watch

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import org.ecangi.agent.cleanv2.ChatTurn
import org.ecangi.agent.iaaa.AnswerSourceFlow
import org.ecangi.agent.iaaa.DenyAllAuthorizations
import org.ecangi.agent.iaaa.MemoryProvider
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.ecangi.agent.iaaa.cite.AssessmentTurns
import org.ecangi.agent.iaaa.library.LibraryKeeper
import org.ecangi.agent.iaaa.modules.ModulePermit
import org.ecangi.agent.iaaa.schedule.DailyWork
import org.ecangi.agent.iaaa.schedule.ScheduleModule
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.ecangi.agent.iaaa.selfcheck.SelfCheckBoundary

/**
 * Looks at everything that is due, then sleeps until the next one is. One piece of work for all of them, so the phone
 * wakes once; nobody watches it, so it can read but never act. His Stop and his switch hold here as everywhere.
 */
class WatchWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    companion object {
        private const val NAME = "eagle-watch"
        private const val STOPPED_MINUTES = 30L
        private const val MINUTE = 60_000L

        /** Sets the one wake-up to the earliest look. */
        fun plan(context: Context, now: Long = System.currentTimeMillis(), policy: ExistingWorkPolicy =
            ExistingWorkPolicy.REPLACE,
                 notBefore: Long = 0) = runCatching {
            val work = WorkManager.getInstance(context)
            val next = next(WatchStore.of(context).all()) ?: return@runCatching work.cancelUniqueWork(NAME)
            work.enqueueUniqueWork(NAME, policy, OneTimeWorkRequestBuilder<WatchWorker>().addTag(ScheduleModule.TAG)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setInitialDelay((maxOf(next, notBefore) - now).coerceAtLeast(0), TimeUnit.MILLISECONDS).build())
        }

        /** Pure: when the next look is due; null = nothing to watch. */
        internal fun next(all: List<Watch>): Long? = all.filter { it.on }.minOfOrNull(::wake)

        internal fun due(all: List<Watch>, now: Long): List<Watch> = all.filter { it.on && wake(it) <= now }.sortedBy(
            ::wake)

        /** The next look, or the moment after his end when that comes first. */
        private fun wake(w: Watch): Long = if (w.until > 0) minOf(w.nextAt, w.until + 1) else w.nextAt
    }

    override suspend fun doWork(): Result {
        if (SelfCheckBoundary.effectsBlocked(kotlin.coroutines.coroutineContext, inputData.getString(
            SelfCheckBoundary.AUDIT_ID)))
            return Result.failure()
        val context = applicationContext
        ScreenPolicy.attach(context)
        var notBefore = 0L
        return try {
            val store = WatchStore.of(context)
            val permit = DailyWork.permit(context)
            if (DailyWork.refusal(permit, ScreenPolicy.stopped.get()) != null) {
                notBefore = System.currentTimeMillis() + STOPPED_MINUTES * MINUTE
            } else each(context, store, permit)
            Result.success()
        } catch (_: org.ecangi.agent.iaaa.deepmemory.SecureJson.Damaged) {
            Result.retry()   // the phone's key is not there yet, such as right after a restart
        } finally {
            // Appended behind this run, so planning never cancels it.
            plan(context, policy = ExistingWorkPolicy.APPEND_OR_REPLACE, notBefore = notBefore)
        }
    }

    private suspend fun each(context: Context, store: WatchStore, permit: ModulePermit?) {
        for (watch in due(store.all(), System.currentTimeMillis())) {
            if (permit?.holds() != true) break
            if (watch.finished(System.currentTimeMillis())) end(context, store, watch)
            else {
                val look = try {
                    DailyWork.whileOn(permit, { store.still(watch) }) { look(context, watch) }
                } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { null }
                if (permit.holds()) settle(context, store, watch, look)
            }
        }
    }

    private suspend fun look(context: Context, watch: Watch): Watch.Look? = AssessmentTurns.owned { turn ->
        val memory = MemoryProvider.getOrInit { File(context.filesDir, "sovereign_memory.json") }
        val question = WatchLook.question(watch)
        // One place in the library for one subject: each look renews it.
        val answer = kotlinx.coroutines.withContext(LibraryKeeper.Under("watch-" + watch.id, watch.subject)) {
            ChatTurn.run(context, memory, DenyAllAuthorizations(), question, emptyList(), turn)
        }
        val reply = ChatTurn.reply(answer, AnswerSourceFlow(), { it }, question = question).message.content
        WatchLook.judge(ModelProviderFactory.create(context), watch, answer, reply)
    }

    private fun settle(context: Context, store: WatchStore, begun: Watch, look: Watch.Look?) {
        val now = System.currentTimeMillis()
        store.update(begun.id) { current ->
            if (!current.on || current.turn != begun.turn) return@update current
            val step = current.after(look, now)
            // What Android refused to show stays owed to him: the next look says it again.
            if (WatchNotices.say(context, step)) step.watch else
                step.watch.copy(owed = WatchNotices.words(step)?.second.orEmpty())
        }
    }

    private fun end(context: Context, store: WatchStore, watch: Watch) {
        store.update(watch.id) { it.copy(on = false, turn = it.turn + 1) }
        WatchNotices.say(context, Watch.Step(watch, Watch.Say.ENDED))
    }
}

package org.ecangi.agent.iaaa.foresight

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
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.AnswerSourceFlow
import org.ecangi.agent.iaaa.DenyAllAuthorizations
import org.ecangi.agent.iaaa.MemoryProvider
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.ecangi.agent.iaaa.cite.AssessmentTurns
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.ecangi.agent.iaaa.notice.Notice
import org.ecangi.agent.iaaa.notice.NoticeKind
import org.ecangi.agent.iaaa.notice.NoticePlace
import org.ecangi.agent.iaaa.notice.Notices
import org.ecangi.agent.iaaa.modules.ModulePermit
import org.ecangi.agent.iaaa.schedule.DailyWork
import org.ecangi.agent.iaaa.schedule.ScheduleModule
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.ecangi.agent.iaaa.selfcheck.SelfCheckBoundary

/**
 * On the day of a forecast Eagle looks up what happened, writes it down and says whether it was right. It only reads.
 */
class ForecastWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    companion object {
        private const val NAME = "eagle-forecast"
        private const val STOPPED_MINUTES = 30L
        private const val MINUTE = 60_000L

        fun plan(context: Context, now: Long = System.currentTimeMillis(), policy: ExistingWorkPolicy =
            ExistingWorkPolicy.REPLACE,
                 notBefore: Long = 0) = runCatching {
            val work = WorkManager.getInstance(context)
            val next = next(ForecastStore.of(context).all()) ?: return@runCatching work.cancelUniqueWork(NAME)
            work.enqueueUniqueWork(NAME, policy, OneTimeWorkRequestBuilder<ForecastWorker>().addTag(ScheduleModule.TAG)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setInitialDelay((maxOf(next, notBefore) - now).coerceAtLeast(0), TimeUnit.MILLISECONDS).build())
        }

        internal fun next(all: List<Forecast>): Long? = all.filter { it.end == Forecast.End.OPEN }.minOfOrNull {
            it.lookAt }

        /** What he reads on the day; null while it is still open. */
        internal fun words(f: Forecast, score: ForecastScore, outcome: String): String? {
            val said = tr("قلتُ إن احتماله %s%.", ForecastScore.percent(f.chance))
            return when (f.end) {
                Forecast.End.OPEN -> null
                Forecast.End.UNCLEAR -> tr("جاء موعد هذا التوقع ولم أجد ما يثبت النتيجة. أخبرني كيف انتهى، فأسجّله.")
                else -> listOfNotNull(outcome, if (f.end == Forecast.End.YES) tr("حدث.") else tr("لم يحدث."), said,
                    if (score.known) tr("خطأ توقعاتي حتى الآن %s، وأقل يعني أدق. من يقول دائماً خمسين بالمئة يأخذ 0.25.", String.format(java.util.Locale.ROOT, "%.2f", score.miss)) else null)
                    .joinToString(" ")
            }
        }
    }

    override suspend fun doWork(): Result {
        if (SelfCheckBoundary.effectsBlocked(kotlin.coroutines.coroutineContext, inputData.getString(
            SelfCheckBoundary.AUDIT_ID))) return Result.failure()
        val context = applicationContext
        ScreenPolicy.attach(context)
        var notBefore = 0L
        return try {
            val store = ForecastStore.of(context)
            val permit = DailyWork.permit(context)
            if (DailyWork.refusal(permit, ScreenPolicy.stopped.get()) != null) {
                notBefore = System.currentTimeMillis() + STOPPED_MINUTES * MINUTE
            } else each(context, store, permit)
            Result.success()
        } catch (_: SecureJson.Damaged) {
            Result.retry()   // the phone's key is not there yet, such as right after a restart
        } finally {
            plan(context, policy = ExistingWorkPolicy.APPEND_OR_REPLACE, notBefore = notBefore)
        }
    }

    private suspend fun each(context: Context, store: ForecastStore, permit: ModulePermit?) {
        for (f in store.all().filter { it.end == Forecast.End.OPEN && it.lookAt <= System.currentTimeMillis() }) {
            if (permit?.holds() != true) break
            val seen = try { DailyWork.whileOn(permit, { store.get(f.id) == f }) { look(context, f) } }
            catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { null }
            if (permit?.holds() == true) settle(context, store, f, seen)
        }
    }

    private suspend fun look(context: Context, f: Forecast): ForecastMind.Outcome? = AssessmentTurns.owned { turn ->
        val memory = MemoryProvider.getOrInit { File(context.filesDir, "sovereign_memory.json") }
        val question = ForecastMind.question(f)
        val answer = ChatTurn.run(context, memory, DenyAllAuthorizations(), question, emptyList(), turn)
        ForecastMind.judge(ModelProviderFactory.create(context), f, answer,
            ChatTurn.reply(answer, AnswerSourceFlow(), { it }, question = question).message.content)
    }

    private fun settle(context: Context, store: ForecastStore, begun: Forecast, seen: ForecastMind.Outcome?) {
        val now = System.currentTimeMillis()
        // He may have settled or changed it himself meanwhile: then his word stands.
        val done = store.update(begun.id) { if (it != begun) it else if (seen == null) it.unseen(now) else it.settled(
            seen.yes, seen.proof, now) }
        if (done?.settledAt != now) return
        val text = words(done, ForecastScore.of(store.all()), seen?.words.orEmpty()) ?: return
        Notices.post(context, Notice(NoticeKind.FORECAST, "forecast-" + done.id, done.question, text,
            NoticePlace.FORECAST, done.id, occasion = now.toString()))
    }
}

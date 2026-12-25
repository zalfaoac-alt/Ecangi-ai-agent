package org.ecangi.agent.iaaa.provider

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import okhttp3.OkHttpClient
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import java.util.concurrent.TimeUnit

/** Uses the existing Doze-compatible scheduler; only approved free quota metadata is read. */
internal class DynamicProviderQuotaWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context,
    params) {
    override suspend fun doWork(): Result {
        val context = applicationContext
        ScreenPolicy.attach(context)
        val policy = FreeProviderPolicy(context)
        val generation = policy.generation
        val stop = ScreenPolicy.stops
        if (!policy.enabled || ScreenPolicy.stopped.get()) return Result.success()
        return try {
            ScreenPolicy.stoppable {
                DynamicProviderQuotaMonitor.refresh(DynamicProviderRegistry(context),
                    { policy.enabled && policy.generation == generation },
                    { ScreenPolicy.stopped.get() || ScreenPolicy.stops != stop }, System.currentTimeMillis()) { profile,
                        guard ->
                    val client = OkHttpClient.Builder().addNetworkInterceptor { chain -> guard(); chain.proceed(chain
                        .request()) }.build()
                    FreeProviderRuntime.readRouterQuota(profile.credential, client, guard)
                }
            }
            Result.success()
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { Result.failure() }
    }

    companion object {
        internal const val WORK = "eagle-provider-quota-monitor"
        internal const val HOURS = 1L

        fun schedule(context: Context) = runCatching {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<DynamicProviderQuotaWorker>(HOURS, TimeUnit.HOURS)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build(
                        ))
        }
    }
}

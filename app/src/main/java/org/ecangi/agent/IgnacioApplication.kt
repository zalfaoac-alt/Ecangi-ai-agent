package org.ecangi.agent

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import android.util.Log

class IgnacioApplication : Application() {
    private val startupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    override fun onCreate() {
        super.onCreate()
        FileExtractor(this).initPdfBox()
        // WorkManager may not be initialized in Robolectric or on a damaged installation.
        // A scheduling failure must never prevent the main Activity from starting.
        runCatching {
            androidx.work.WorkManager.getInstance(this).enqueueUniquePeriodicWork(
                "ignacio_daily_check",
                androidx.work.ExistingPeriodicWorkPolicy.KEEP,
                androidx.work.PeriodicWorkRequestBuilder<DailyCheckWorker>(24, java.util.concurrent.TimeUnit.HOURS).build()
            )
        }.onFailure { Log.e("IgnacioDailyCheck", "Unable to schedule daily check", it) }
        startupScope.launch {
            runCatching {
                SwarmRecoveryWorker.ensurePeriodic(this@IgnacioApplication)
                SwarmRecoveryWorker.schedule(this@IgnacioApplication)
            }
                .onFailure { Log.e("IgnacioRecovery", "Unable to schedule safe recovery", it) }
        }
        runCatching {
            org.ecangi.agent.cognitive.EpisodicCompactionWorker.install(this)
        }.onFailure { Log.e("IgnacioEpisodes", "Unable to schedule compaction", it) }
        startupScope.launch {
            runCatching { SovereignMigration.ensure(this@IgnacioApplication) }
                .onFailure { Log.e("IgnacioMigration", "Migration failed", it) }
        }
    }
}

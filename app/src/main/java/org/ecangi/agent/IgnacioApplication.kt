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
        androidx.work.WorkManager.getInstance(this).enqueueUniquePeriodicWork(
            "ignacio_daily_check",
            androidx.work.ExistingPeriodicWorkPolicy.KEEP,
            androidx.work.PeriodicWorkRequestBuilder<DailyCheckWorker>(24, java.util.concurrent.TimeUnit.HOURS).build()
        )
        startupScope.launch {
            runCatching { SovereignMigration.ensure(this@IgnacioApplication) }
                .onFailure { Log.e("IgnacioMigration", "Migration failed", it) }
        }
    }
}

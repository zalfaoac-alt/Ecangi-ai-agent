package org.ecangi.agent.iaaa.diag

import android.content.Context
import androidx.work.Configuration

/** WorkManager as Android starts it by itself, and in addition every error of a background worker is written down. */
internal object WorkFailures {
    fun configuration(context: Context): Configuration = Configuration.Builder()
        .setWorkerExecutionExceptionHandler { info -> Diagnostics.workerFailed(context, info.workerClassName, info.throwable) }
        .build()
}

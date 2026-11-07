package org.ecangi.agent

import android.app.Application
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

class IgnacioApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        // A synchronous startup barrier prevents service/activity from reading legacy JSON.
        SovereignMigration.ensure(this)
    }
}

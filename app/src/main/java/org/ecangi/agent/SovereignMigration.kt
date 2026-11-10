package org.ecangi.agent

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import androidx.room.withTransaction

/** Process-wide barrier: no task operations until verified import completes. */
object SovereignMigration {
    @Volatile private var ready = false
    private val mutex = Mutex()
    suspend fun ensure(context: Context) = mutex.withLock {
        if (ready) return@withLock
        val app = context.applicationContext
        val prefs = app.getSharedPreferences("ignacio-sovereign", Context.MODE_PRIVATE)
        DataSafetyManager.protect(app)
        val db = SovereignDatabase.get(app)
        // Even if prefs is true, the DB marker is checked by the importer.
        withContext(Dispatchers.IO) {
            db.withTransaction {
                JsonToRoomImporter(app, db).importExisting()
                LegacyContentImporter(app, db).importExisting()
                LegacyTaskConversationBackfill.run(db)
            }
        }
        check(prefs.edit().putBoolean("is_json_migrated", true).commit()) {
            "Unable to persist migration completion"
        }
        ready = true
    }
}

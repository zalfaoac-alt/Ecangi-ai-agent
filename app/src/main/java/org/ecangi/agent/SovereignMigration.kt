package org.ecangi.agent

import android.content.Context
import kotlinx.coroutines.runBlocking
import androidx.room.withTransaction

/** Process-wide barrier: no task operations until verified import completes. */
object SovereignMigration {
    @Volatile private var ready = false
    @Synchronized fun ensure(context: Context) {
        if (ready) return
        val app = context.applicationContext
        val prefs = app.getSharedPreferences("ignacio-sovereign", Context.MODE_PRIVATE)
        DataSafetyManager.protect(app)
        val db = SovereignDatabase.get(app)
        // Even if prefs is true, the DB marker is checked by the importer.
        runBlocking {
            db.withTransaction {
                JsonToRoomImporter(app, db).importExisting()
                LegacyContentImporter(app, db).importExisting()
            }
        }
        check(prefs.edit().putBoolean("is_json_migrated", true).commit()) {
            "Unable to persist migration completion"
        }
        ready = true
    }
}

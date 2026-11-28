package org.ecangi.agent.deepmemory

import androidx.test.platform.app.InstrumentationRegistry
import net.zetetic.database.sqlcipher.SQLiteDatabase
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/**
 * Compatibility gate for deep memory M1 (binding decision: SQLCipher + FTS5, no plaintext on disk).
 * Runs on the device/emulator: the native library, FTS5 availability, encrypted round-trip,
 * no plaintext in the database file, and a wrong key failing closed.
 */
class SqlCipherGateTest {
    private val dir: File get() = InstrumentationRegistry.getInstrumentation().targetContext.filesDir
    private val needle = "zxqvorbitalneedle7741"
    private val key = "gate-key-0123456789abcdef".toByteArray()

    @Test fun sqlcipherFts5RoundTripLeavesNoPlaintextAndRejectsWrongKey() {
        System.loadLibrary("sqlcipher")
        val file = File(dir, "gate-${System.nanoTime()}.db").also { it.delete() }

        val db = SQLiteDatabase.openOrCreateDatabase(file, key, null, null, null)
        db.rawQuery("PRAGMA compile_options", null).use { c ->
            var fts5 = false
            while (c.moveToNext()) if (c.getString(0).contains("ENABLE_FTS5")) fts5 = true
            assertTrue("FTS5 must be compiled in", fts5)
        }
        db.execSQL("CREATE VIRTUAL TABLE gate USING fts5(body)")
        db.execSQL("INSERT INTO gate(body) VALUES (?)", arrayOf("plain sentence containing $needle for search"))
        db.rawQuery("SELECT body FROM gate WHERE gate MATCH ?", arrayOf(needle)).use { c ->
            assertTrue("FTS5 MATCH must find the row", c.moveToFirst())
        }
        db.close()

        assertFalse("database file must not contain plaintext", file.readBytes().toString(Charsets.ISO_8859_1).contains(needle))

        // The library rejects a wrong key while opening (SQLiteNotADatabaseException): fail closed, nothing rewritten.
        try {
            val wrong = SQLiteDatabase.openOrCreateDatabase(file, "wrong-key".toByteArray(), null, null, null)
            wrong.rawQuery("SELECT count(*) FROM gate", null).use { it.moveToFirst() }
            wrong.close()
            fail("a wrong key must not open the database")
        } catch (expected: net.zetetic.database.sqlcipher.SQLiteException) {
            // fail closed
        }
        assertTrue("the encrypted file must still exist after a wrong-key attempt", file.exists() && file.length() > 0)
        file.delete()
    }
}

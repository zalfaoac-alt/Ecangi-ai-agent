package org.ecangi.agent.e2e

import android.content.Context
import android.content.ContextWrapper
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.iaaa.MemoryProvider
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.junit.rules.ExternalResource
import java.io.File
import java.util.UUID
import javax.crypto.KeyGenerator

/** A test's own Eagle: its own files, settings and memory key, all removed afterwards; the app's data is never touched. */
class OwnFolder : ExternalResource() {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    val name = "own-test-" + UUID.randomUUID()
    private val root = File(app.noBackupFilesDir, name)
    private val before = DeviceKey.override
    /** One registry of modules serves the whole program: it stands aside, with what other tests put into it. */
    private val modules = ModuleRegistry::class.java.getDeclaredField("shared").apply { isAccessible = true }
    private var modulesBefore: Any? = null
    val context: Context = over(app)

    /** The same own Eagle, with the language and the look of [base]. */
    fun over(base: Context): Context = object : ContextWrapper(base) {
        override fun getApplicationContext(): Context = this
        override fun getFilesDir() = File(root, "files").apply { mkdirs() }
        override fun getNoBackupFilesDir() = File(root, "private").apply { mkdirs() }
        override fun getDatabasePath(database: String) = File(root, database)
        override fun getSharedPreferences(preferences: String, mode: Int) = app.getSharedPreferences("$name-$preferences", mode)
    }

    override fun before() {
        root.mkdirs()
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        DeviceKey.override = { key }
        modulesBefore = modules.get(null)
        modules.set(null, null)
        MemoryProvider.resetForTests()
    }

    override fun after() {
        DeviceKey.override = before
        modules.set(null, modulesBefore)
        MemoryProvider.resetForTests()
        root.deleteRecursively()
        File(app.dataDir, "shared_prefs").listFiles().orEmpty().filter { it.name.startsWith(name) }
            .forEach { app.deleteSharedPreferences(it.nameWithoutExtension) }
    }
}

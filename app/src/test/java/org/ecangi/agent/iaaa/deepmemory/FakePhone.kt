package org.ecangi.agent.iaaa.deepmemory

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import org.ecangi.agent.iaaa.MemoryProvider
import java.io.File

/** One installation of Eagle in a folder: its files, its settings and its own memory key. */
internal class FakePhone(private val root: File) : ContextWrapper(null) {
    private val settings = mutableMapOf<String, SharedPreferences>()
    private val key = KeyWrap.newKey()

    override fun getApplicationContext(): Context = this
    override fun getFilesDir() = File(root, "files").also { it.mkdirs() }
    override fun getNoBackupFilesDir() = File(root, "no_backup").also { it.mkdirs() }
    override fun getDatabasePath(name: String) = File(root, "databases/$name")
    override fun getSharedPreferences(name: String, mode: Int) = settings.getOrPut(name) { FakePreferences() }

    /** [safe] null = the phone's key is simply there. */
    fun start(safe: KeySafe? = null) {
        MemoryProvider.resetForTests()
        DeviceKey.resetForTests()
        if (safe == null) DeviceKey.override = { key } else { DeviceKey.override = null; DeviceKey.safe = safe }
        DeviceKey.init(filesDir)
    }

    companion object {
        fun stop() {
            MemoryProvider.resetForTests()
            DeviceKey.override = null
            DeviceKey.resetForTests()
            MemoryWriteHealth.Kind.entries.forEach(MemoryWriteHealth::saved)
        }
    }
}

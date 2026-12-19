package org.ecangi.agent.voice.live

import android.util.AtomicFile
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.MemoryCrypto
import java.io.File
import javax.crypto.SecretKey

/**
 * The imported Firebase configuration is sealed with the phone's own key;
 * on the phone it is never written in plain text.
 */
internal object LabConfigStore {
    fun encode(raw: String, key: SecretKey?): ByteArray {
        val plain = raw.toByteArray(Charsets.UTF_8)
        return if (key == null) plain else MemoryCrypto.seal(key, plain)
    }

    fun decode(data: ByteArray, key: SecretKey?): String {
        if (!MemoryCrypto.isSealed(data)) return String(data, Charsets.UTF_8)
        return String(MemoryCrypto.open(requireNotNull(key) { "KEY_UNAVAILABLE" }, data), Charsets.UTF_8)
    }

    fun write(file: File, raw: String) {
        val key = DeviceKey.get()
        check(key != null || !DeviceKey.onPhone) { "KEY_UNAVAILABLE" }
        val atomic = AtomicFile(file)
        val stream = atomic.startWrite()
        try { stream.write(encode(raw, key)); atomic.finishWrite(stream) }
        catch (e: Exception) { atomic.failWrite(stream); throw e }
    }

    fun read(file: File): String = decode(file.readBytes(), DeviceKey.get())
}

package org.ecangi.agent.iaaa.radar

import android.content.Context
import android.util.AtomicFile
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.MemoryCrypto
import javax.crypto.SecretKey
import java.io.File
import java.io.FileNotFoundException

/** Device-only authorization and delivery ledger. Never fall back to an older successful scan on corruption. */
internal class EncryptedRadarPersistence(context: Context) : RadarPersistence {
    private val file = File(context.noBackupFilesDir, "radar_state.json")
    private val atomic = AtomicFile(file)

    init { DeviceKey.init(context) }

    override fun read(): RadarState {
        val bytes = try {
            atomic.readFully()
        } catch (missing: FileNotFoundException) {
            if (file.exists() || File(file.path + ".bak").exists() || File(file.path + ".new").exists()) throw missing
            return RadarState()
        }
        return RadarSealedState.open(bytes, checkNotNull(DeviceKey.get()))
    }

    override fun write(next: RadarState) {
        val bytes = RadarSealedState.seal(next, checkNotNull(DeviceKey.get()))
        val stream = atomic.startWrite()
        try {
            stream.write(bytes)
            atomic.finishWrite(stream)
        } catch (failure: java.io.IOException) {
            atomic.failWrite(stream)
            throw failure
        }
        check(read() == next) { "Radar state write not verified" }
    }
}

internal object RadarSealedState {
    fun seal(state: RadarState, key: SecretKey): ByteArray =
        MemoryCrypto.seal(key, RadarStateCodec.encode(state).toByteArray(Charsets.UTF_8))

    fun open(bytes: ByteArray, key: SecretKey): RadarState {
        require(MemoryCrypto.isSealed(bytes)) { "Radar state is not sealed" }
        return RadarStateCodec.decode(String(MemoryCrypto.open(key, bytes), Charsets.UTF_8))
    }
}

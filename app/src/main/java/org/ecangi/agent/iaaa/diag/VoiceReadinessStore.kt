package org.ecangi.agent.iaaa.diag

import android.content.Context
import org.ecangi.agent.cleanv2.VoiceReadinessReport
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.json.JSONObject
import java.io.File

/** Phase 5A keeps only the latest coded readiness snapshot. Audio and recognizer text are never stored here. */
internal class VoiceReadinessStore(private val file: File) {
    companion object {
        fun forApp(context: Context): VoiceReadinessStore {
            DeviceKey.init(context)
            return VoiceReadinessStore(File(context.filesDir, "diag/voice-readiness.json"))
        }
    }

    fun save(report: VoiceReadinessReport) = synchronized(VoiceReadinessStore::class.java) {
        SecureJson.write(file, report.json().toString())
    }

    fun latest(): VoiceReadinessReport? = synchronized(VoiceReadinessStore::class.java) {
        var report: VoiceReadinessReport? = null
        SecureJson.read(file) { report = VoiceReadinessReport.decode(JSONObject(it)) }
        report
    }
}

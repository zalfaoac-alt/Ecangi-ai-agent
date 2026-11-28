package org.ecangi.agent.iaaa.diag

import org.ecangi.agent.cleanv2.VoiceReadinessReport
import org.ecangi.agent.cleanv2.VoiceReadinessReport.*
import org.ecangi.agent.cleanv2.VoiceSettings
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class VoiceReadinessStoreTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun latestSnapshotIsSeparateFromIncidentsAndContainsOnlyCodedEvidence() {
        val file = File(temp.root, "voice.json")
        val store = VoiceReadinessStore(file)
        val report = VoiceReadinessReport(123, "build", VoiceSettings.Language.FRENCH,
            listOf(Row(Check.STT_INPUT, Status.INCONCLUSIVE, Evidence.DEVICE, Finding.UNSAFE_CAPTURE, "fr-FR")))
        assertNull(store.latest())
        store.save(report)
        assertEquals(report, store.latest())
        store.save(report.copy(checkedAt = 124))
        assertEquals(124L, store.latest()?.checkedAt)
        assertFalse(file.readText().contains("transcript"))
    }
}

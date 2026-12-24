package org.ecangi.agent.iaaa.promises

import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.crypto.spec.SecretKeySpec

class CommitmentStateStoreTest {
    @get:Rule val folder = TemporaryFolder()

    @After fun clean() { DeviceKey.override = null }

    @Test fun aFreshPhoneStartsAutomaticAndChangesAreKept() {
        val store = CommitmentStateStore(folder.root)
        assertTrue(store.load().settings.on)
        store.change { it.copy(settings = it.settings.copy(alerts = CommitmentPace.DAILY), lastSearch = 9) }
        val again = CommitmentStateStore(folder.root).load()
        assertEquals(CommitmentPace.DAILY, again.settings.alerts)
        assertEquals(9, again.lastSearch)
    }

    @Test fun unreadableChoicesKeepItOffInsteadOfGuessing() {
        File(folder.root, CommitmentStateStore.FILE_NAME).writeText("""{"settings":{"on":"perhaps"}}""")
        assertFalse(CommitmentStateStore(folder.root).load().settings.on)
    }

    @Test fun damagedChoicesStayOffAlsoAfterTheyWereSetAsideUntilHeChoosesAgain() {
        DeviceKey.override = { SecretKeySpec(ByteArray(32) { 7 }, "AES") }   // as on the phone: damage is set aside
        File(folder.root, CommitmentStateStore.FILE_NAME).writeText("{broken")
        repeat(3) {
            val store = CommitmentStateStore(folder.root)
            assertFalse("read $it", store.load().settings.on)
            assertFalse(store.readable())
        }
        val store = CommitmentStateStore(folder.root)
        store.change { it.copy(settings = it.settings.copy(on = true, sources = setOf(CommitmentSource.CALENDAR))) }
        assertTrue(CommitmentStateStore(folder.root).readable())
        assertEquals(setOf(CommitmentSource.CALENDAR), CommitmentStateStore(folder.root).load().settings.sources)
    }
}

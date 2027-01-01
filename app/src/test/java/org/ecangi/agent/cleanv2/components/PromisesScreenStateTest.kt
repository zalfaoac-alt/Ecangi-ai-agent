package org.ecangi.agent.cleanv2.components

import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.R
import org.ecangi.agent.iaaa.promises.PromiseStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PromisesScreenStateTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun savedScanNoticeIsBoundToTheScannedAccountAfterRecreation() = runBlocking {
        val result = mutableStateOf(intArrayOf(0, -1))
        val account = mutableStateOf<String?>(null)
        val selection = mutableStateOf<String?>(null)
        val store = PromiseStore(folder.newFolder())
        val notice = PromisesNotice(R.string.promises_scan_partial, 0)
        val initial = PromisesScreenState(result, account, selection)
        initial.load(store)
        initial.select("B")
        initial.saveScan(notice, "B")
        val recreated = PromisesScreenState(result, account, selection)
        assertNull(recreated.displayNotice("B"))
        recreated.load(store)
        assertEquals("B", recreated.visibleScope())
        assertEquals(notice, recreated.displayNotice("B"))
        assertNull(recreated.displayNotice("A"))
        recreated.saveScan(PromisesNotice(R.string.promises_scan_stopped))
        assertEquals(PromisesNotice(R.string.promises_scan_stopped), recreated.displayNotice("A"))
    }
}

package org.ecangi.agent.media

import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DuplicateReportTest {
    @Test fun countsOnlyRedundantCopies() {
        val a = DuplicateImage(Uri.parse("content://media/a"), 1024, "a")
        val b = DuplicateImage(Uri.parse("content://media/b"), 1024, "b")
        val c = DuplicateImage(Uri.parse("content://media/c"), 1024, "c")
        val report = DuplicateReport(12, 3, 0, listOf(DuplicateGroup("abc", listOf(a,b,c))))
        assertEquals(2, report.duplicateFiles)
        assertEquals(2048L, report.redundantBytes)
    }
    @Test fun singletonGroupsDoNotCount() {
        val a = DuplicateImage(Uri.parse("content://media/a"), 99, "a")
        val report = DuplicateReport(1, 0, 0, emptyList())
        assertEquals(0, report.duplicateFiles)
        assertEquals(0L, report.redundantBytes)
    }
}

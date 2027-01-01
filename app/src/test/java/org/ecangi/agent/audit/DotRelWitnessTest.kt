package org.ecangi.agent.audit

import org.ecangi.agent.cleanv2.FileIntake
import org.ecangi.agent.iaaa.execution.RetryPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.InputStream
import java.util.concurrent.CancellationException

/** Dot's witnesses on 63accf68 for the reliability area (REL-R01, REL-R02), with Dot's own values. All were red there.
 * */
class DotRelWitnessTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun providerPermissionLossCannotLeavePartialFileVisible() {
        val to = File(tmp.root, "partial.txt")
        val source = object : InputStream() {
            var first = true
            override fun read(): Int = throw UnsupportedOperationException()
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (!first) throw SecurityException("synthetic permission loss")
                first = false
                return "partial".toByteArray().also { it.copyInto(b, off) }.size
            }
        }
        assertNotNull(runCatching { FileIntake.receive(source, to) }.exceptionOrNull())
        assertFalse("failed import must not leave apparently usable partial document", to.exists())
    }

    @Test fun cancelledProgressCannotLeaveUncommittedFileVisible() {
        val to = File(tmp.root, "cancelled.txt")
        val failure = runCatching {
            FileIntake.receive("fixture".toByteArray().inputStream(), to) {
                throw CancellationException("synthetic lifecycle cancellation") }
        }.exceptionOrNull()
        assertTrue(failure is CancellationException)
        assertFalse("cancelled import must remove uncommitted destination", to.exists())
    }

    @Test fun jitterCannotPushWaitPastDocumentedCap() {
        assertTrue("documented 30-minute maximum must hold even with jitter",
            RetryPolicy.delayMillis(20, jitter = 1.0) <= RetryPolicy.CAP_MILLIS)
    }
}

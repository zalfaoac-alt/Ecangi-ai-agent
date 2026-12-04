package org.ecangi.agent.iaaa.documents

import java.io.File
import java.nio.file.FileAlreadyExistsException
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AtomicOutputTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun cancellationAfterVerificationPublishesNothingAndCleansScratch() {
        val output = File(tmp.root, "report.txt")
        assertThrows(CancellationException::class.java) {
            AtomicOutput.stage(tmp.root) { staging ->
                staging.writeText("finished bytes")
                AtomicOutput.proof(staging) {}
                assertFalse(output.exists())
                AtomicOutput.publish(staging, output) { throw CancellationException("cancel") }
            }
        }
        assertFalse(output.exists())
        assertTrue(File(tmp.root, ".staging").listFiles().orEmpty().none { it.name.startsWith("pending-") })
    }

    @Test fun publishedBytesMatchReceiptAndSecondWriteNeverOverwrites() {
        val target = File(tmp.root, "report.txt")
        val expected = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        val proof = AtomicOutput.stage(tmp.root) { staging ->
            staging.writeText("abc")
            assertFalse(target.exists())
            val checked = AtomicOutput.proof(staging) {}
            AtomicOutput.publish(staging, target) {}
            checked
        }
        assertEquals(3L, proof.bytes)
        assertEquals(expected, proof.sha256)
        assertThrows(FileAlreadyExistsException::class.java) {
            AtomicOutput.stage(tmp.root) { staging ->
                staging.writeText("wrong bytes")
                AtomicOutput.publish(staging, target) {}
            }
        }
        assertEquals("abc", target.readText())
        assertTrue(File(tmp.root, ".staging").listFiles().orEmpty().none { it.name.startsWith("pending-") })
    }
    @Test fun competingCallsToTheSameNameProduceOneCompleteWinner() {
        val target = File(tmp.root, "one.txt")
        val pool = java.util.concurrent.Executors.newFixedThreadPool(2)
        try {
            val first = pool.submit<Boolean> { attempt(target, "first".repeat(1000)) }
            val second = pool.submit<Boolean> { attempt(target, "second".repeat(1000)) }
            val a = first.get(5, java.util.concurrent.TimeUnit.SECONDS)
            val b = second.get(5, java.util.concurrent.TimeUnit.SECONDS)
            assertTrue(a xor b)
            assertEquals(if (a) "first".repeat(1000) else "second".repeat(1000), target.readText())
        } finally { pool.shutdownNow() }
    }

    private fun attempt(target: File, content: String) = try {
        AtomicOutput.stage(tmp.root) { staging ->
            staging.writeText(content)
            AtomicOutput.proof(staging) {}
            AtomicOutput.publish(staging, target) {}
        }
        true
    } catch (_: FileAlreadyExistsException) { false }
}

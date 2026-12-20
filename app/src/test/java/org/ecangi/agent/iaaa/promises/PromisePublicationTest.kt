package org.ecangi.agent.iaaa.promises

import org.ecangi.agent.iaaa.composio.ComposioModule
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.MemoryCrypto
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.ecangi.agent.iaaa.modules.ModuleAuditLog
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.KeyGenerator

class PromisePublicationTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun stopDuringEncryptedPreparationMustNotPublish() {
        val permit = CountDownLatch(1)
        val atFinalEncode = CountDownLatch(1)
        val preparing = AtomicBoolean()
        val keyReads = AtomicInteger()
        val key = KeyGenerator.getInstance("AES").apply { init(128) }.generateKey()
        val worker = Executors.newSingleThreadExecutor()
        val previousOverride = DeviceKey.override
        ScreenPolicy.resume()
        DeviceKey.override = {
            if (preparing.get() && keyReads.incrementAndGet() == 3) {
                atFinalEncode.countDown()
                check(permit.await(10, TimeUnit.SECONDS)) { "Fixture did not release final encryption" }
            }
            key
        }
        try {
            val row = PromiseRecord(
                "diagnostic", PromiseKind.OWED_BY_OWNER, "Synthetic", "fixture@example.test",
                "I will send the report.", null, "fixture-thread", "fixture-message",
                "I will send the report.", 1L, sourceAccount = "a".repeat(64)
            )
            val store = PromiseStore(folder.root)
            assertEquals(1, store.merge(listOf(row)))
            val file = File(folder.root, PromiseStore.FILE_NAME)
            val original = file.readBytes()
            val reviewed = setOf(ReviewedPromiseSource(row.sourceThreadId, row.sourceMessageId))
            val write = worker.submit<Int> {
                preparing.set(true)
                store.mergeScan(emptyList(), row.sourceAccount, reviewed) {
                    check(!ScreenPolicy.stopped.get()) { "Stopped" }
                }
            }
            try {
                assertTrue(
                    "The encrypted write path must reach the deterministic barrier",
                    atFinalEncode.await(10, TimeUnit.SECONDS)
                )
                assertTrue("Primary is unchanged at Stop", original.contentEquals(file.readBytes()))
                ScreenPolicy.stopAll()
                assertTrue(ScreenPolicy.stopped.get())
            } finally {
                permit.countDown()
            }
            val result = runCatching { write.get(10, TimeUnit.SECONDS) }
            assertTrue("Stop is still active", ScreenPolicy.stopped.get())
            assertTrue(
                "The primary must remain byte-for-byte intact after Stop",
                original.contentEquals(file.readBytes())
            )
            assertEquals(listOf(row), store.load())
            assertEquals("Stopped", result.exceptionOrNull()?.cause?.message)
            assertTrue("No previous copy was published", !File(file.path + ".prev").exists())
        } finally {
            permit.countDown()
            worker.shutdownNow()
            DeviceKey.override = previousOverride
            ScreenPolicy.resume()
        }
    }

    @Test fun aCurrentLeaseCommitsAndRetainsThePreviousEncryptedRecord() {
        val registry = fixtureRegistry()
        val lease = checkNotNull(PromisePublication.admit(registry) { true })
        val previousOverride = DeviceKey.override
        val key = KeyGenerator.getInstance("AES").apply { init(128) }.generateKey()
        DeviceKey.override = { key }
        try {
            val row = fixtureRecord()
            val store = PromiseStore(folder.root)
            assertEquals(1, store.merge(listOf(row)))
            val primary = File(folder.root, PromiseStore.FILE_NAME)
            val before = SecureJson.decode(primary.readBytes())
            val reviewed = setOf(ReviewedPromiseSource(row.sourceThreadId, row.sourceMessageId))
            assertEquals(0, store.mergeScan(emptyList(), row.sourceAccount, reviewed, publication = lease))
            val previous = File(primary.path + ".prev")
            assertTrue(MemoryCrypto.isSealed(primary.readBytes()))
            assertTrue(MemoryCrypto.isSealed(previous.readBytes()))
            assertEquals(before, SecureJson.decode(previous.readBytes()))
            assertEquals(listOf(row.copy(needsReview = true)), store.load())
        } finally {
            DeviceKey.override = previousOverride
        }
    }

    @Test fun disablingThenReenablingCannotPublishWithTheOldLease() {
        val registry = fixtureRegistry()
        val old = checkNotNull(PromisePublication.admit(registry) { true })
        assertTrue(registry.setEnabled(ComposioModule.ID, false, byOwner = false))
        assertTrue(registry.setEnabled(ComposioModule.ID, true, confirmed = true, byOwner = false))
        var writes = 0
        val stale = runCatching { old.publish({}, { writes++ }) }
        assertTrue(stale.exceptionOrNull() is PromiseScan.Unavailable)
        assertEquals(0, writes)
        checkNotNull(PromisePublication.admit(registry) { true }).publish({}, { writes++ })
        assertEquals(1, writes)
    }

    @Test fun stoppingThenResumingCannotPublishWithTheOldLease() {
        val registry = fixtureRegistry()
        val listener: (Boolean) -> Unit = { if (it) registry.invalidateForStop() }
        ScreenPolicy.addStopListener(listener)
        try {
            val old = checkNotNull(PromisePublication.admit(registry) { true })
            ScreenPolicy.stopAll()
            ScreenPolicy.resume()
            var writes = 0
            val stale = runCatching { old.publish({}, { writes++ }) }
            assertTrue(stale.exceptionOrNull() is PromiseScan.Unavailable)
            assertEquals(0, writes)
            checkNotNull(PromisePublication.admit(registry) { true }).publish({}, { writes++ })
            assertEquals(1, writes)
        } finally {
            ScreenPolicy.removeStopListener(listener)
            ScreenPolicy.resume()
        }
    }

    @Test fun aDamagedPrimaryIsSetAsideWithoutReplacingItsPreviousGoodCopy() {
        val previousOverride = DeviceKey.override
        val key = KeyGenerator.getInstance("AES").apply { init(128) }.generateKey()
        DeviceKey.override = { key }
        try {
            val row = fixtureRecord()
            val store = PromiseStore(folder.root)
            assertEquals(1, store.merge(listOf(row)))
            val primary = File(folder.root, PromiseStore.FILE_NAME)
            val prior = primary.readBytes()
            val backup = File(primary.path + ".prev").apply { writeBytes(prior) }
            val damaged = byteArrayOf(42, 17, 23)
            primary.writeBytes(damaged)
            val reviewed = setOf(ReviewedPromiseSource(row.sourceThreadId, row.sourceMessageId))
            assertEquals(0, store.mergeScan(emptyList(), row.sourceAccount, reviewed))
            assertEquals(listOf(row.copy(needsReview = true)), store.load())
            assertTrue(prior.contentEquals(backup.readBytes()))
            val kept = checkNotNull(folder.root.listFiles()).single { it.name.startsWith(primary.name + ".damaged-") }
            assertTrue(damaged.contentEquals(kept.readBytes()))
        } finally {
            DeviceKey.override = previousOverride
        }
    }

    @Test fun restoreStartingAtPublicationLeavesTheCanonicalFileUnchanged() {
        val row = fixtureRecord()
        val store = PromiseStore(folder.root)
        assertEquals(1, store.merge(listOf(row)))
        val primary = File(folder.root, PromiseStore.FILE_NAME)
        val prior = primary.readBytes()
        val holdBefore = SecureJson.restoreHeld
        val restoreBeforePublish = PromisePublication.Permit { checkpoint, publish ->
            SecureJson.restoreHeld = true
            checkpoint()
            publish()
        }
        try {
            val reviewed = setOf(ReviewedPromiseSource(row.sourceThreadId, row.sourceMessageId))
            val rejected = runCatching {
                store.mergeScan(emptyList(), row.sourceAccount, reviewed, publication = restoreBeforePublish)
            }
            assertTrue(rejected.exceptionOrNull() is SecureJson.Damaged)
            assertTrue(prior.contentEquals(primary.readBytes()))
            assertTrue(!File(primary.path + ".prev").exists())
            assertTrue(checkNotNull(folder.root.list()).none { it.startsWith(".promises-stage-") })
        } finally {
            SecureJson.restoreHeld = holdBefore
        }
    }

    @Test fun anUnreadableScanDoesNotQuarantineEitherCanonicalCopyBeforePublication() {
        val primary = File(folder.root, PromiseStore.FILE_NAME)
        val previous = File(primary.path + ".prev")
        val invalidPrimary = byteArrayOf(42)
        val invalidPrevious = byteArrayOf(12)
        primary.writeBytes(invalidPrimary)
        previous.writeBytes(invalidPrevious)
        val result = runCatching { PromiseStore(folder.root).mergeScan(emptyList(), null, emptySet()) }
        assertTrue(result.exceptionOrNull() is SecureJson.Damaged)
        assertTrue(invalidPrimary.contentEquals(primary.readBytes()))
        assertTrue(invalidPrevious.contentEquals(previous.readBytes()))
    }

    private fun fixtureRegistry(): ModuleRegistry {
        ScreenPolicy.resume()
        val base = folder.newFolder()
        return ModuleRegistry(File(base, "modules.json"), ModuleAuditLog(File(base, "audit.jsonl"))).also { registry ->
            registry.register(ComposioModule(
                hasKey = { true }, discover = { error("Not a connector test") }, catalog = { error("No catalog") },
                link = { error("No account linking") }, ownerText = { error("No model") }
            ))
            check(registry.setEnabled(ComposioModule.ID, true, confirmed = true, byOwner = false))
        }
    }

    private fun fixtureRecord() = PromiseRecord(
        "fixture-promise", PromiseKind.OWED_BY_OWNER, "Synthetic", "fixture@example.test",
        "I will send the report.", null, "fixture-thread", "fixture-message",
        "I will send the report.", 1L, sourceAccount = "a".repeat(64)
    )
}

package org.ecangi.agent.iaaa.promises

import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.MemoryCrypto
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate
import javax.crypto.KeyGenerator

class PromiseStoreTest {
    @get:Rule val folder = TemporaryFolder()
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Before fun setUp() { DeviceKey.override = { key } }
    @After fun tearDown() { DeviceKey.override = null }

    @Test fun recordsSurviveReopenEncryptedAndDedupeKeepsOwnerDisposition() {
        val record = sample()
        val store = PromiseStore(folder.root)
        assertEquals(1, store.merge(listOf(record)))
        assertTrue(store.setStatus(record.id, PromiseStatus.DONE))
        assertEquals(0, store.merge(listOf(record.copy(id = "reissued", what = " I  will send\tthe file. "))))

        val file = File(folder.root, PromiseStore.FILE_NAME)
        assertTrue(MemoryCrypto.isSealed(file.readBytes()))
        assertFalse(file.readBytes().decodeToString().contains(record.evidenceQuote))
        assertEquals(listOf(record.copy(status = PromiseStatus.DONE)), PromiseStore(folder.root).load())
        assertFalse(store.setStatus("unknown", PromiseStatus.DISMISSED))
    }

    @Test fun secretsAreRejectedBeforeAnyRecordIsWritten() {
        val words = listOf("Verification code: " + "129" + "847", List(4) { "1111" }.joinToString(" "))
        val store = PromiseStore(folder.root)
        words.forEach { evidence ->
            val unsafe = sample().copy(evidenceQuote = evidence)
            assertFalse(PromiseStore.isPersistable(unsafe))
            assertTrue(runCatching { store.merge(listOf(sample(), unsafe)) }.isFailure)
        }
        assertEquals(emptyList<PromiseRecord>(), store.load())
        assertFalse(File(folder.root, PromiseStore.FILE_NAME).exists())
    }

    @Test fun pendingRestoreDoesNotAllowNormalWrites() {
        val store = PromiseStore(folder.root)
        assertEquals(1, store.merge(listOf(sample())))
        val held = SecureJson.restoreHeld
        SecureJson.restoreHeld = true
        try {
            assertTrue(runCatching { store.setStatus(sample().id, PromiseStatus.DONE) }.isFailure)
            assertEquals(PromiseStatus.OPEN, store.load().single().status)
        } finally {
            SecureJson.restoreHeld = held
        }
    }

    @Test fun distinctDirectionPartyAndEvidenceDoNotCollapseWithSameSummary() {
        val row = sample()
        val other = row.copy(id = "p2", kind = PromiseKind.OWED_TO_OWNER)
        val anotherParty = row.copy(id = "p3", counterpartyAddress = "another@example.invalid")
        val anotherEvidence = row.copy(id = "p4", evidenceQuote = "I will send the second file.")
        val store = PromiseStore(folder.root)
        assertEquals(4, store.merge(listOf(row, other, anotherParty, anotherEvidence)))
        assertEquals(listOf(row, other, anotherParty, anotherEvidence), store.load())
        assertEquals(0, store.merge(listOf(row.copy(id = "repeat", what = "Send the file"))))
    }

    @Test fun completedOldDeadlineCannotSuppressNewDeadlineButSameSourceStillDedupes() {
        val first = sample().copy(due = LocalDate.parse("2026-12-22"))
        val second = first.copy(id = "fresh", sourceMessageId = "message_second", due = LocalDate.parse("2026-12-29"))
        val store = PromiseStore(folder.root)
        assertEquals(1, store.merge(listOf(first)))
        assertTrue(store.setStatus(first.id, PromiseStatus.DONE))
        assertEquals(1, store.merge(listOf(second)))
        assertEquals(0, store.merge(listOf(second.copy(id = "legacy_id", due = null))))
        assertEquals(listOf(first.copy(status = PromiseStatus.DONE), second), store.load())
        store.restore(listOf(second.copy(id = "imported_id", due = null)))
        assertEquals(listOf(first.copy(status = PromiseStatus.DONE), second), store.load())
    }

    @Test fun groundedIdentityDatesSurviveBackupEvenWhenModelDatesWereOmitted() {
        val first = sample().copy(due = null, evidenceDate = LocalDate.parse("2026-12-22"))
        val second = first.copy(id = "fresh", sourceMessageId = "message_second",
            evidenceDate = LocalDate.parse("2026-12-29"))
        val restored = PromiseStore.decode(PromiseStore.encode(listOf(first, second)))
        val store = PromiseStore(folder.root)
        assertEquals(2, store.merge(restored))
        assertEquals(0, store.merge(listOf(second.copy(id = "same_source"))))
        assertEquals(listOf(first, second), store.load())
        assertFalse(PromiseStore.isPersistable(first.copy(due = LocalDate.parse("2026-12-29"))))
    }

    @Test fun opaqueIdentifiersWithLongDigitRunsAreStoredBackedUpAndRestored() {
        val digits = sample().copy(id = "1234567890123456789012", sourceThreadId = "18590123456789012345",
            sourceMessageId = "99887766554433221100")
        assertTrue(PromiseStore.isPersistable(digits))
        val store = PromiseStore(folder.root)
        assertEquals(1, store.merge(listOf(digits)))
        assertEquals(listOf(digits), PromiseStore(folder.root).load())
        val backup = PromiseStore.encode(PromiseStore(folder.root).load())
        assertEquals(listOf(digits), PromiseStore.decode(backup))
        val fresh = PromiseStore(folder.newFolder())
        fresh.restore(PromiseStore.decode(backup))
        assertEquals(listOf(digits), fresh.load())
    }

    @Test fun freeTextAndKeyShapedIdentifiersAreStillRefusedWhateverTheIdentifiersLookLike() {
        val digits = sample().copy(id = "1234567890123456789012", sourceThreadId = "18590123456789012345")
        val card = List(4) { "4111" }.joinToString(" ")
        listOf(digits.copy(what = "I will pay $card."), digits.copy(evidenceQuote = "Card $card"),
            digits.copy(counterpartyName = card),
            sample().copy(sourceThreadId = "sk-abcdefghijklmnopqrstuv"),
            sample().copy(id = "sk-abcdefghijklmnopqrstuv")).forEach {
            assertFalse(it.toString(), PromiseStore.isPersistable(it))
        }
        assertTrue(runCatching { PromiseStore(folder.root).merge(listOf(digits.copy(what = "Card $card"))) }.isFailure)
        assertEquals(emptyList<PromiseRecord>(), PromiseStore(folder.root).load())
    }

    @Test fun conflictingIdentityUnderTheSameIdRejectsRestoreBeforeWritingAnyRows() {
        val row = sample().copy(sourceAccount = "a".repeat(64))
        val store = PromiseStore(folder.root)
        assertEquals(1, store.merge(listOf(row)))
        val primary = File(folder.root, PromiseStore.FILE_NAME)
        val before = primary.readBytes()
        val different = row.copy(id = "independent", evidenceQuote = "I will send the invoice.")
        val conflict = row.copy(evidenceQuote = "I will send the contract.")
        assertTrue(runCatching { store.restore(listOf(different, conflict)) }.isFailure)
        assertTrue(before.contentEquals(primary.readBytes()))
        assertEquals(listOf(row), store.load())
    }

    @Test fun sameReminderCannotBeDispatchedAgainAfterReopenAndIsPortable() {
        val row = sample()
        val store = PromiseStore(folder.root)
        store.merge(listOf(row))
        val minute = java.time.LocalDateTime.parse("2035-04-05T10:30")
        assertTrue(store.reserveReminder(row, minute))
        val reopened = PromiseStore(folder.root)
        assertFalse(reopened.reserveReminder(reopened.load().single(), minute))
        reopened.linkReminder(row.id, minute, "1234abcd")
        val archive = PromiseStore.decode(PromiseStore.encode(reopened.load()))
        assertEquals(mapOf(minute.toString() to "1234abcd"), archive.single().reminderHistory)
        val copy = PromiseStore(folder.newFolder("destination"))
        copy.restore(archive)
        assertFalse(copy.reserveReminder(copy.load().single(), minute))
    }

    @Test fun damagedCopiesRemainUnavailableOnSecondReadAndDoNotAcceptNormalWrites() {
        val primary = File(folder.root, PromiseStore.FILE_NAME)
        val previous = File(primary.path + ".prev")
        primary.writeText("broken primary")
        previous.writeText("broken previous")
        repeat(2) {
            assertTrue(runCatching { PromiseStore(folder.root).load() }.exceptionOrNull() is SecureJson.Damaged)
        }
        assertTrue(runCatching { PromiseStore(folder.root).merge(listOf(sample())) }.isFailure)
        assertFalse(primary.exists())
        assertEquals(setOf("broken primary", "broken previous"),
            folder.root.listFiles().orEmpty().filter { ".damaged-" in it.name }.map(File::readText).toSet())
    }

    @Test fun goodPreviousSurvivesWriteAfterReadingWrongSchemaPrimary() {
        val row = sample()
        val primary = File(folder.root, PromiseStore.FILE_NAME)
        val previous = File(primary.path + ".prev")
        val store = PromiseStore(folder.root)
        previous.writeBytes(SecureJson.encode(PromiseStore.encode(listOf(row)).toString()))
        primary.writeBytes(SecureJson.encode("""[{"invalid":"schema"}]"""))
        val safeBackup = previous.readBytes()
        assertEquals(listOf(row), store.load())
        assertTrue(store.setStatus(row.id, PromiseStatus.DONE))
        assertEquals(PromiseStatus.DONE, store.load().single().status)
        assertTrue(safeBackup.contentEquals(previous.readBytes()))
    }

    @Test fun unavailableDeviceKeyDoesNotReplaceOrSetAsideEncryptedPromises() {
        val store = PromiseStore(folder.root)
        assertEquals(1, store.merge(listOf(sample())))
        val file = File(folder.root, PromiseStore.FILE_NAME)
        val bytes = file.readBytes()
        DeviceKey.override = { null }
        try {
            assertTrue(runCatching { store.load() }.exceptionOrNull() is SecureJson.Damaged)
            assertTrue(runCatching { store.setStatus(sample().id, PromiseStatus.DONE) }.isFailure)
            assertTrue(bytes.contentEquals(file.readBytes()))
            assertFalse(folder.root.listFiles().orEmpty().any { ".damaged-" in it.name })
        } finally {
            DeviceKey.override = { key }
        }
        assertEquals(listOf(sample()), store.load())
    }

    @Test fun authorizedRestoreCanPopulateAStoreThatWasSetAside() {
        val primary = File(folder.root, PromiseStore.FILE_NAME)
        primary.writeText("unreadable prior data")
        val store = PromiseStore(folder.root)
        assertTrue(runCatching { store.load() }.isFailure)
        val restoring = SecureJson.restoring
        val writer = SecureJson.restoreWriter.get()
        try {
            SecureJson.restoring = true
            SecureJson.restoreWriter.set(true)
            store.restore(listOf(sample()))
        } finally {
            SecureJson.restoreWriter.set(writer)
            SecureJson.restoring = restoring
        }
        assertEquals(listOf(sample()), store.load())
        assertTrue(folder.root.listFiles().orEmpty().any { ".damaged-" in it.name })
    }

    @Test fun wrongShapeAndUnicodeSecretsAreRejectedBeforeWrite() {
        val row = sample()
        val unsafeRows = listOf(row.copy(sourceMessageId = "../invalid"),
            row.copy(counterpartyName = " "), row.copy(counterpartyAddress = "not-an-email"),
            row.copy(counterpartyAddress = ".reader@-example.invalid"),
            row.copy(what = "x".repeat(201)),
            row.copy(evidenceQuote = "Verification code: " + "١٢٣" + "٤٥٦"))
        val store = PromiseStore(folder.root)
        unsafeRows.forEach {
            assertFalse(PromiseStore.isPersistable(it))
            assertTrue(runCatching { store.merge(listOf(row, it)) }.isFailure)
        }
        assertEquals(emptyList<PromiseRecord>(), store.load())
    }

    @Test fun distinctGmailAccountsWithSameProviderIdsKeepIndependentDispositions() {
        val row = sample()
        val encoded = PromiseStore.encode(listOf(row, row.copy(id = "p2")))
        encoded.getJSONObject(0).put("sourceAccount", "a".repeat(64))
        encoded.getJSONObject(1).put("sourceAccount", "b".repeat(64))
        val scoped = PromiseStore.decode(encoded)
        val store = PromiseStore(folder.root)
        assertEquals(2, store.merge(scoped))
        assertTrue(store.setStatus(row.id, PromiseStatus.DONE))
        assertEquals(listOf(PromiseStatus.DONE, PromiseStatus.OPEN), store.load().map { it.status })
        assertEquals(0, store.merge(scoped))
    }

    @Test fun legacyBackupWithoutAccountRemainsUnverifiedAndIndependentOfNewScan() {
        val original = sample()
        val legacy = PromiseStore.encode(listOf(original))
        assertFalse(legacy.getJSONObject(0).has("sourceAccount"))
        val unbound = PromiseStore.decode(legacy).single()
        assertEquals(null, unbound.sourceAccount)
        val verified = original.copy(id = "p2", sourceAccount = "a".repeat(64))
        val store = PromiseStore(folder.root)
        store.restore(listOf(unbound))
        assertEquals(1, store.merge(listOf(verified)))
        assertEquals(listOf(unbound, verified), PromiseStore(folder.root).load())
    }

    @Test fun conflictingLocalIdAndInvalidAccountCannotModifyExistingRows() {
        val first = sample().copy(sourceAccount = "a".repeat(64))
        val store = PromiseStore(folder.root)
        assertEquals(1, store.merge(listOf(first)))
        assertTrue(runCatching { store.merge(listOf(first.copy(sourceAccount = "b".repeat(64)))) }.isFailure)
        val encoded = PromiseStore.encode(listOf(first))
        encoded.getJSONObject(0).put("sourceAccount", "account-provider-id")
        assertTrue(runCatching { PromiseStore.decode(encoded) }.isFailure)
        assertEquals(listOf(first), store.load())
    }

    @Test fun scanFlagsOnlyOpenRowsFromExactlyReviewedVerifiedSourcesAndCanClearFlag() {
        val original = sample().copy(sourceAccount = "a".repeat(64))
        val unchecked = original.copy(id = "unchecked", sourceMessageId = "message-other",
            evidenceQuote = "I will print the copy.")
        val otherAccount = original.copy(id = "other", sourceAccount = "b".repeat(64))
        val done = original.copy(id = "done", status = PromiseStatus.DONE, evidenceQuote = "I will make the backup.")
        val dismissed = original.copy(id = "dismissed", status = PromiseStatus.DISMISSED,
            evidenceQuote = "I will prepare the exhibits.")
        val originalRows = listOf(original, unchecked, otherAccount, done, dismissed)
        val store = PromiseStore(folder.root)
        assertEquals(5, store.merge(originalRows))
        val checked = setOf(ReviewedPromiseSource(original.sourceThreadId, original.sourceMessageId))
        assertEquals(0, store.mergeScan(emptyList(), original.sourceAccount, emptySet()))
        assertEquals(originalRows, store.load())
        assertEquals(0, store.mergeScan(emptyList(), original.sourceAccount, checked))
        assertEquals(listOf(original.copy(needsReview = true), unchecked, otherAccount, done, dismissed),
            PromiseStore(folder.root).load())
        assertEquals(0, store.mergeScan(listOf(original), original.sourceAccount, checked))
        assertEquals(originalRows, store.load())
    }

    @Test fun contextualUncertaintyPersistsWithoutReplacingOwnerDisposition() {
        val first = sample().copy(sourceAccount = "a".repeat(64))
        val uncertain = first.copy(needsReview = true)
        val checked = setOf(ReviewedPromiseSource(first.sourceThreadId, first.sourceMessageId))
        val store = PromiseStore(folder.root)
        assertEquals(1, store.mergeScan(listOf(uncertain), first.sourceAccount, checked))
        assertEquals(listOf(uncertain), PromiseStore(folder.root).load())
        assertEquals(0, store.mergeScan(listOf(first), first.sourceAccount, checked))
        assertEquals(listOf(first), store.load())
        assertEquals(0, store.mergeScan(listOf(uncertain), first.sourceAccount, checked))
        assertEquals(listOf(uncertain), store.load())
        assertTrue(store.setStatus(first.id, PromiseStatus.DONE))
        assertEquals(0, store.mergeScan(listOf(uncertain), first.sourceAccount, checked))
        assertEquals(listOf(first.copy(status = PromiseStatus.DONE)), store.load())
    }

    @Test fun legacyMissingReviewFlagAndRestorePreserveOwnerDecision() {
        val original = sample()
        val oldRow = PromiseStore.encode(listOf(original))
        oldRow.getJSONObject(0).remove("needsReview")
        assertEquals(original, PromiseStore.decode(oldRow).single())
        val store = PromiseStore(folder.root)
        assertEquals(1, store.merge(listOf(original.copy(status = PromiseStatus.DISMISSED))))
        store.restore(listOf(original.copy(needsReview = true)))
        assertEquals(listOf(original.copy(status = PromiseStatus.DISMISSED)), store.load())
    }

    @Test fun revokedScanCannotChangeEncryptedBytesAtTheWriteBoundary() {
        val row = sample().copy(sourceAccount = "a".repeat(64))
        val store = PromiseStore(folder.root)
        assertEquals(1, store.merge(listOf(row)))
        val file = java.io.File(folder.root, PromiseStore.FILE_NAME)
        val before = file.readBytes()
        val checked = setOf(ReviewedPromiseSource(row.sourceThreadId, row.sourceMessageId))
        val stopped = runCatching {
            store.mergeScan(emptyList(), row.sourceAccount, checked) { throw IllegalStateException("STOPPED") }
        }.exceptionOrNull()
        assertEquals("STOPPED", stopped?.message)
        assertTrue(before.contentEquals(file.readBytes()))
        assertEquals(listOf(row), store.load())
    }

    @Test fun everyWriteGivesAnotherRevisionAndAReadDoesNot() {
        val row = sample().copy(sourceAccount = "a".repeat(64))
        val store = PromiseStore(folder.root)
        val start = PromiseStore.revision.get()
        store.merge(listOf(row))
        val merged = PromiseStore.revision.get()
        assertTrue(merged > start)
        store.load()
        assertEquals(merged, PromiseStore.revision.get())
        store.mergeScan(emptyList(), row.sourceAccount,
            setOf(ReviewedPromiseSource(row.sourceThreadId, row.sourceMessageId)))
        val scanned = PromiseStore.revision.get()
        assertTrue(scanned > merged)
        store.setStatus(row.id, PromiseStatus.DONE)
        assertTrue(PromiseStore.revision.get() > scanned)
    }

    private fun sample() = PromiseRecord(
        "p1", PromiseKind.OWED_BY_OWNER, "A Reader", "reader@example.invalid", "I will send the file.",
        LocalDate.parse("2026-12-21"), "thread-a", "message-a", "I will send the file.", 1L
    )

    @Test fun aConversationStaysWithTheRouteThatSavedItFirst() {
        val composio = "a".repeat(64)
        val direct = "b".repeat(64)
        val first = sample().copy(id = "c".repeat(64), sourceAccount = composio)
        PromiseStore(folder.root).merge(listOf(first))
        val again = first.copy(id = "d".repeat(64), sourceAccount = direct, needsReview = true)
        val later = again.copy(id = "e".repeat(64), sourceMessageId = "message-b", evidenceQuote = "I will call you.",
            what = "I will call you.")
        val other = again.copy(id = "f".repeat(64), sourceThreadId = "thread-b")
        val reviewed = setOf(ReviewedPromiseSource(first.sourceThreadId, first.sourceMessageId))
        val store = PromiseStore(folder.root, setOf(composio))
        assertEquals(2, store.mergeScan(listOf(again, later, other), direct, reviewed))
        val rows = store.load()
        assertEquals(listOf(composio, composio, direct), rows.map { it.sourceAccount })
        assertTrue("the exact source was read again and is less sure now", rows.first().needsReview)
        assertEquals(0, store.mergeScan(listOf(again, later, other), direct, reviewed))
        assertEquals("without the other route, accounts stay apart", 2,
            PromiseStore(folder.root).mergeScan(listOf(again, later), direct, emptySet()))
    }
}

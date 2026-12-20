package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.R
import org.ecangi.agent.iaaa.promises.PromiseKind
import org.ecangi.agent.iaaa.promises.PromiseRecord
import org.ecangi.agent.iaaa.promises.PromiseStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale

class PromisesScreenTest {
    private fun row(id: String, kind: PromiseKind, status: PromiseStatus, due: LocalDate? = null) =
        PromiseRecord(id, kind, "Fixture", "fixture@example.test", "A promised report.", due,
            "thread123", "mail123", "I will send the report.", 1L, status)

    @Test fun sectionsIncludeOnlyOpenPromisesInDueOrderWithUndatedLast() {
        val earlier = LocalDate.of(2026, 12, 21)
        val rows = listOf(
            row("undated", PromiseKind.OWED_BY_OWNER, PromiseStatus.OPEN),
            row("first", PromiseKind.OWED_BY_OWNER, PromiseStatus.OPEN, earlier),
            row("second", PromiseKind.OWED_BY_OWNER, PromiseStatus.OPEN, earlier.plusDays(1)),
            row("other", PromiseKind.OWED_TO_OWNER, PromiseStatus.OPEN),
            row("closed", PromiseKind.OWED_BY_OWNER, PromiseStatus.DONE),
            row("dismissed", PromiseKind.OWED_TO_OWNER, PromiseStatus.DISMISSED)
        )
        assertEquals(listOf("first", "second", "undated"),
            PromisesPresentation.open(rows, PromiseKind.OWED_BY_OWNER).map { it.id })
        assertEquals(listOf("other"), PromisesPresentation.open(rows, PromiseKind.OWED_TO_OWNER).map { it.id })
    }

    @Test fun separateAccountAndLegacyRecordsDoNotShareEitherSection() {
        val first = "a".repeat(64)
        val second = "a".repeat(12) + "b".repeat(52)
        val rows = listOf(
            row("legacy", PromiseKind.OWED_BY_OWNER, PromiseStatus.OPEN),
            row("first-owner", PromiseKind.OWED_BY_OWNER, PromiseStatus.OPEN).copy(sourceAccount = first),
            row("second-owner", PromiseKind.OWED_BY_OWNER, PromiseStatus.OPEN).copy(sourceAccount = second),
            row("first-other", PromiseKind.OWED_TO_OWNER, PromiseStatus.OPEN).copy(sourceAccount = first),
            row("second-other", PromiseKind.OWED_TO_OWNER, PromiseStatus.OPEN).copy(sourceAccount = second)
        )
        val scopes = PromisesPresentation.scopes(rows)
        assertEquals(listOf(first, second, ""), scopes)
        assertEquals(listOf("legacy"), PromisesPresentation.open(rows, PromiseKind.OWED_BY_OWNER, "").map { it.id })
        assertEquals(listOf("first-owner"),
            PromisesPresentation.open(rows, PromiseKind.OWED_BY_OWNER, first).map { it.id })
        assertEquals(listOf("second-other"),
            PromisesPresentation.open(rows, PromiseKind.OWED_TO_OWNER, second).map { it.id })
        assertEquals("a".repeat(13), PromisesPresentation.scopeSuffix(first, scopes))
        assertEquals("a".repeat(12) + "b", PromisesPresentation.scopeSuffix(second, scopes))
    }

    @Test fun aPromiseForReviewIsStillOpenAndOtherStatusesDoNotShowTheWarning() {
        val flagged = row("review", PromiseKind.OWED_BY_OWNER, PromiseStatus.OPEN).copy(needsReview = true)
        assertEquals(listOf(flagged), PromisesPresentation.open(listOf(flagged), PromiseKind.OWED_BY_OWNER))
        assertEquals(R.string.promises_review_unconfirmed, PromisesPresentation.reviewNotice(flagged))
        assertNull(PromisesPresentation.reviewNotice(flagged.copy(needsReview = false)))
        assertNull(PromisesPresentation.reviewNotice(flagged.copy(status = PromiseStatus.DONE)))
        assertNull(PromisesPresentation.reviewNotice(flagged.copy(status = PromiseStatus.DISMISSED)))
    }

    @Test fun failedScanIsNotShownAsSuccess() {
        assertEquals(PromisesNotice(R.string.promises_scan_failed), PromisesPresentation.scanNotice(null, false))
        assertEquals(PromisesNotice(R.string.promises_not_connected), PromisesPresentation.scanNotice(null, true))
        assertEquals(PromisesNotice(R.string.promises_scan_failed), PromisesPresentation.scanNotice(-1, false))
        assertEquals(PromisesNotice(R.string.promises_scan_done, 0), PromisesPresentation.scanNotice(0, false))
    }

    @Test fun truncatedScanNeverShowsCompleteEvenWithZeroNewPromises() {
        assertEquals(PromisesNotice(R.string.promises_scan_partial, 0),
            PromisesPresentation.scanNotice(0, false, partial = true))
    }

    @Test fun sourceLinkUsesOnlyExactThreadIdAndFixedGmailHost() {
        assertEquals("https://mail.google.com/mail/#all/thread123", PromisesPresentation.mailUrl("thread123"))
        assertNull(PromisesPresentation.mailUrl("https://example.test"))
        assertNull(PromisesPresentation.mailUrl("../drafts"))
        assertNull(PromisesPresentation.mailUrl(""))
    }

    @Test fun englishDateDoesNotInventTimeAndReminderConvertsFromBeirut() {
        val saved = Locale.getDefault()
        try {
            Locale.setDefault(Locale.FRANCE)
            assertEquals("Mon 21 Dec 2026", PromisesPresentation.date(LocalDate.of(2026, 12, 21)))
        } finally {
            Locale.setDefault(saved)
        }
        assertEquals(LocalDateTime.of(2026, 12, 21, 15, 0),
            PromisesPresentation.reminderMinute(LocalDateTime.of(2026, 12, 21, 17, 0), ZoneId.of("UTC")))
    }
}

package org.ecangi.agent.iaaa.promises

import org.ecangi.agent.iaaa.promises.CommitmentFixtures.NOW
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.at
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CommitmentSettingsTest {
    @Test fun automaticFromTheStartButNoFolderIsOpen() {
        val fresh = CommitmentSettings()
        assertTrue(CommitmentSource.entries.all(fresh::allows))
        assertTrue(fresh.allowedFolders.isEmpty())
        assertFalse(CommitmentSettings(on = false).allows(CommitmentSource.GMAIL))
        assertFalse(CommitmentSettings(sources = setOf(CommitmentSource.CHATS)).allows(CommitmentSource.GMAIL))
    }

    @Test fun everyChoiceIsKept() {
        val chosen = CommitmentSettings(on = false, sources = setOf(CommitmentSource.FILES),
            allowedFolders = setOf("content://a", "content://b"), blockedFolders = setOf("content://a/private"),
            search = CommitmentPace.THREE_HOURS, alerts = CommitmentPace.HALF_HOUR, briefing = false,
            briefingHour = 10, daysBefore = 3, escalate = false, autoUpdate = false, drafts = false, learn = false,
            backfillDays = 90)
        val text = CommitmentSettings.encode(chosen).toString()
        assertEquals(chosen, CommitmentSettings.decode(JSONObject(text)))
        val strange = JSONObject(text).put("briefingHour", 40).put("backfillDays", 5000)
        assertEquals(12, CommitmentSettings.decode(strange).briefingHour)
        assertEquals(7, CommitmentSettings.decode(strange).backfillDays)
        assertThrows(IllegalArgumentException::class.java) {
            CommitmentSettings.decode(JSONObject(text).put("search", "SOMETIMES"))
        }
    }

    @Test fun aPaceInMinutesToleratesAnEarlyWakeUp() {
        val minute = 60_000L
        assertTrue(CommitmentPace.HALF_HOUR.due(0, NOW))
        assertTrue(CommitmentPace.HALF_HOUR.due(NOW - 29 * minute, NOW))
        assertFalse(CommitmentPace.HALF_HOUR.due(NOW - 20 * minute, NOW))
        assertFalse(CommitmentPace.HOUR.due(NOW - 45 * minute, NOW))
        assertTrue("a clock set back never silences it", CommitmentPace.HOUR.due(NOW + minute, NOW))
    }

    @Test fun twiceADayMeansNineAndSixInBeirutEvenWhenAndroidIsLate() {
        val pace = CommitmentPace.TWICE_DAILY
        assertTrue(pace.due(at("2026-12-23T18:10"), at("2026-12-24T09:40")))
        assertFalse(pace.due(at("2026-12-24T09:40"), at("2026-12-24T17:59")))
        assertTrue(pace.due(at("2026-12-24T09:40"), at("2026-12-24T18:00")))
        assertFalse(CommitmentPace.DAILY.due(at("2026-12-24T09:05"), at("2026-12-25T08:59")))
        assertTrue(CommitmentPace.DAILY.due(at("2026-12-24T09:05"), at("2026-12-25T09:00")))
    }
}

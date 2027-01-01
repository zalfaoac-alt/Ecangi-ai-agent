package org.ecangi.agent.iaaa.predictive

import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PredictiveAuthorityTest {
    @get:Rule val dir = TemporaryFolder()
    private val fixture by lazy { PredictiveFixture(dir.root) }
    private val runtime get() = fixture.runtime
    @After fun resume() = ScreenPolicy.resume(byOwner = true)

    @Test fun consentIsRefusedWhileStoppedRestoringOrSwitchedOff() {
        fixture.device.restoring = true
        assertFalse(runtime.configure(fixture.registry, true, false, false))
        fixture.device.restoring = false
        ScreenPolicy.stopAll()
        assertFalse(runtime.configure(fixture.registry, true, false, false))
        ScreenPolicy.resume()
        fixture.registry.setEnabled(PredictiveModule.ID, false)
        assertFalse(runtime.configure(fixture.registry, true, false, false))
        assertEquals(PredictiveConsent(), runtime.consent.value)
    }

    @Test fun dailyWorkNeedsASelectedSourceAndANewConsentReplacesTheOldOne() {
        fixture.consent(promises = false, daily = true)
        assertFalse(runtime.consent.value.daily)
        assertFalse("replace" in fixture.device.log)
        val first = fixture.consent(daily = true)
        assertEquals("replace", fixture.device.log.last())
        assertNotEquals(first, fixture.consent(radar = true, daily = false))
        assertEquals("cancel-work", fixture.device.log.last())
        assertEquals(PredictiveSelection(promises = true, radar = true, daily = false),
            PredictiveSelection(runtime.consent.value))
    }

    @Test fun savedConsentSurvivesARestartAndKeepsItsExistingSchedule() {
        fixture.consent(daily = true)
        val restarted = fixture.open()
        assertEquals(runtime.consent.value, restarted.consent.value)
        fixture.device.log.clear()
        restarted.start()
        assertEquals(listOf("keep"), fixture.device.log)
    }

    @Test fun startingWithoutDailyConsentOrWhileStoppedSchedulesNothing() {
        fixture.consent(daily = false)
        fixture.device.log.clear()
        fixture.open().start()
        assertTrue(fixture.device.log.isEmpty())
        fixture.consent(daily = true)
        ScreenPolicy.stopAll()
        fixture.device.log.clear()
        runtime.start()
        assertFalse("keep" in fixture.device.log)
    }

    @Test fun ownerStopEndsConsentAndItsWorkAndResumeDoesNotBringItBack() {
        fixture.consent(daily = true)
        fixture.device.log.clear()
        ScreenPolicy.stopAll()
        assertEquals(PredictiveConsent(), runtime.consent.value)
        assertEquals(listOf("cancel-work", "cancel-alert"), fixture.device.log)
        ScreenPolicy.resume()
        assertEquals(PredictiveConsent(), runtime.consent.value)
        assertEquals(PredictiveConsent(), fixture.open().consent.value)
    }

    @Test fun aProcessThatStartsWhileStoppedRevokesTheSavedConsent() {
        fixture.consent(daily = true)
        val saved = fixture.prefs.values.toMap()
        ScreenPolicy.stopAll()
        fixture.marker.delete()
        fixture.prefs.values.putAll(saved)
        assertEquals(PredictiveConsent(), fixture.open().consent.value)
        assertTrue(fixture.marker.isFile)
    }

    @Test fun revocationHoldsWhenThePreferencesCannotBeWritten() {
        fixture.consent(daily = true)
        fixture.prefs.writable = false
        assertTrue(fixture.registry.setEnabled(PredictiveModule.ID, false))
        assertEquals(true, fixture.prefs.values["daily"])
        assertEquals(PredictiveConsent(), fixture.open().consent.value)
    }

    @Test fun aRevocationThatCannotBeSavedAnywhereIsReportedAndStillEndsTheWork() {
        fixture.consent(daily = true)
        fixture.prefs.writable = false
        assertTrue(fixture.marker.mkdir())
        assertFalse(fixture.registry.setEnabled(PredictiveModule.ID, false))
        assertEquals(PredictiveConsent(), runtime.consent.value)
        assertEquals(listOf("cancel-work", "cancel-alert"), fixture.device.log.takeLast(2))
    }

    @Test fun consentThatCannotBeSavedIsNotGranted() {
        fixture.prefs.writable = false
        assertFalse(runtime.configure(fixture.registry, true, false, true))
        assertEquals(PredictiveConsent(), runtime.consent.value)
        assertFalse("replace" in fixture.device.log)
    }

    @Test fun moduleStartsOffNeedsConfirmationAndExportsNoTool() {
        val module = PredictiveModule(runtime)
        assertEquals(org.ecangi.agent.iaaa.modules.ModuleRisk.MEDIUM, module.risk)
        assertTrue(module.tools.isEmpty() && module.toolPermissions.isEmpty() && module.androidPermissions.isEmpty())
        fixture.registry.setEnabled(PredictiveModule.ID, false)
        assertFalse(fixture.registry.setEnabled(PredictiveModule.ID, true))
        val row = fixture.registry.rows.value.single { it.id == PredictiveModule.ID }
        assertEquals("Predictive Intelligence", row.name)
        assertTrue(row.description.startsWith("Local review") && !row.enabled)
    }
}

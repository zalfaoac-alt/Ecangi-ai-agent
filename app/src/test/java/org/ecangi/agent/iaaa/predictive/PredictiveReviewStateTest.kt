package org.ecangi.agent.iaaa.predictive

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.predictive.PredictiveFixture.Companion.signal
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PredictiveReviewStateTest {
    @get:Rule val dir = TemporaryFolder()
    private val fixture by lazy { PredictiveFixture(dir.root) }
    private val state by lazy { PredictiveReviewState(fixture.runtime, fixture.registry) }
    private val consent get() = fixture.runtime.consent.value
    private val row = signal("a")
    @After fun resume() = ScreenPolicy.resume(byOwner = true)

    @Test fun nothingIsReadBeforeTheOwnerSelectsASource() = runBlocking {
        state.reload(consent)
        fixture.consent(promises = false)
        state.reload(consent)
        assertNull(state.result)
        assertFalse(state.failed || state.busy)
        assertEquals(0, fixture.evidence.promiseReads)
    }

    @Test fun aReviewStopsBeingVisibleTheMomentItsConsentEnds() = runBlocking {
        fixture.evidence.promises = { listOf(row) }
        fixture.consent()
        state.reload(consent)
        assertEquals(1, state.visible()?.cards?.size)
        ScreenPolicy.stopAll()
        assertNotNull(state.result)
        assertNull(state.visible())
    }

    @Test fun evidenceThatKeepsChangingClearsTheOldCardsAndSaysSo() = runBlocking {
        fixture.evidence.promises = { listOf(row) }
        fixture.consent()
        state.reload(consent)
        fixture.evidence.promises = { read -> listOf(signal("v$read")) }
        coroutineScope { state.launch(this) { read(consent.token) } }
        assertNull(state.result)
        assertTrue(state.evidenceChanged)
        assertFalse(state.failed || state.busy)
        assertEquals("predictive-evidence-changed", PredictiveContent.status(state).single().tag)
        fixture.evidence.promises = { listOf(row) }
        state.reload(consent)
        assertFalse(state.evidenceChanged)
        assertEquals(1, state.visible()?.cards?.size)
    }

    @Test fun aSecondTapWhileBusyDoesNothing() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        var second = false
        coroutineScope {
            state.launch(this) { gate.await() }
            assertTrue(state.busy)
            assertEquals(1, PredictiveContent.status(state).size)
            state.launch(this) { second = true }
            gate.complete(Unit)
        }
        assertFalse(second || state.busy)
    }

    @Test fun savingTheSelectionBecomesTheConsentAndARefusedSaveIsShown() = runBlocking {
        val selection = PredictiveSelection(promises = true, radar = false, daily = true)
        assertTrue(selection.changed(consent))
        state.save(selection)
        assertFalse(state.failed)
        assertFalse(selection.changed(consent))
        assertTrue(selection.reviewable(consent))
        fixture.device.restoring = true
        state.save(selection.copy(daily = false))
        assertTrue(state.failed)
        assertEquals(PredictiveLook.ERROR, PredictiveContent.status(state).single().look)
    }

    @Test fun selectionWithoutSourceOrSavedTokenIsNotReviewable() {
        val none = PredictiveSelection(promises = false, radar = false, daily = false)
        assertFalse(none.anySource)
        assertFalse(none.reviewable(PredictiveConsent("token")))
        assertFalse(none.copy(radar = true).reviewable(PredictiveConsent(radar = true)))
        assertFalse(none.copy(radar = true).reviewable(PredictiveConsent("token")))
        assertTrue(none.copy(radar = true).reviewable(PredictiveConsent("token", radar = true)))
    }

    @Test fun anUnexpectedFailureOrALostConsentIsShownAsAFailure() = runBlocking {
        coroutineScope { state.launch(this) { error("unexpected") } }
        assertTrue(state.failed)
        coroutineScope { state.launch(this) { read("expired") } }
        assertTrue(state.failed)
        assertNull(state.result)
    }

    @Test fun dismissingRefreshesTheReviewAndAStaleAnswerClearsIt() = runBlocking {
        fixture.evidence.promises = { listOf(row) }
        fixture.consent()
        state.reload(consent)
        val shown = requireNotNull(state.visible())
        state.respond(shown, shown.cards.single().id, Feedback.DISMISS)
        assertFalse(state.failed)
        assertEquals(0, state.visible()?.cards?.size)
        state.respond(shown, shown.cards.single().id, Feedback.USEFUL)
        assertTrue(state.failed)
        assertNull(state.result)
    }

    @Test fun aReviewNotificationOpensOnlyBehindTheAppLock() {
        val request = PredictiveReviewRequest()
        request.launched(null, "android.intent.action.MAIN")
        request.lockChanged(locked = false)
        assertFalse(request.open)
        request.arrived("android.intent.action.SEND")
        assertFalse(request.open)
        request.lockChanged(locked = true)
        request.arrived(PredictiveNotification.REVIEW_ACTION)
        assertTrue(request.requested)
        assertFalse(request.open)
        request.lockChanged(locked = false)
        assertTrue(request.open)
        request.close()
        assertFalse(request.open)
        request.launched(false, PredictiveNotification.REVIEW_ACTION)
        assertFalse("A closed review must not reopen when the phone is turned", request.requested)
        request.launched(null, PredictiveNotification.REVIEW_ACTION)
        assertTrue(request.open)
    }
}

package org.ecangi.agent.e2e

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.GroqKeyStore
import org.ecangi.agent.R
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.ecangi.agent.iaaa.creative.InMemoryFeedbackStore
import org.ecangi.agent.iaaa.creative.InsightModule
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.predictive.*
import org.ecangi.agent.iaaa.promises.*
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

@RunWith(AndroidJUnit4::class)
class PredictiveAcceptanceTest : InstrumentationBase() {
    @get:Rule(order = 2) val compose = createComposeRule()

    @Test fun ownerSelectedLocalCommitmentShowsEvidenceAndDismissalSurvivesRescanAndStop() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val registry = ModuleRegistry.forApp(app)
        ScreenPolicy.resume(byOwner = true)
        assertTrue(registry.setEnabled(PredictiveModule.ID, true, confirmed = true))
        assertTrue(registry.setEnabled(InsightModule.ID, true, confirmed = true))
        val keys = GroqKeyStore(app, "composio")
        val createdFixtureKey = keys.read().isBlank()
        if (createdFixtureKey) keys.save("offline-predictive-test-fixture")
        assertTrue(registry.setEnabled("composio", true, confirmed = true))
        ModelProviderFactory.modelOverride = { error("Predictive Intelligence must not call any model") }
        DeviceKey.init(app)
        val seed = java.util.UUID.randomUUID().toString().replace("-", "")
        val now = Instant.now()
        val due = LocalDate.now(ZoneId.of("Asia/Beirut")).plusDays(1)
        val row = PromiseRecord(seed, PromiseKind.OWED_BY_OWNER, "Fixture", "fixture@example.com",
            "Review the synthetic draft", due, "thread_$seed", "message_$seed", "I will review the draft on $due.",
            now.minusSeconds(5).toEpochMilli(), sourceAccount = "a".repeat(64), evidenceDate = due)
        val store = PromiseStore(app.filesDir)
        val runtime = PredictiveRuntime.get(app)
        try {
            assertEquals(1, store.merge(listOf(row)))
            assertTrue(runtime.configure(registry, false, false, false))
            compose.setContent { MaterialTheme { predictiveScreen(registry) {} } }
            compose.onNodeWithTag("predictive-screen").assertIsDisplayed()
            assertTrue(runtime.consent.value.promises.not())
            compose.onNodeWithTag("predictive-promises").performClick()
            compose.onNodeWithTag("predictive-save").performScrollTo().performClick()
            val id = runBlocking {
                PredictiveEngine(InMemoryFeedbackStore()).recommend(
                    PredictiveSources.promises(listOf(row), now), LocalDate.now(ZoneId.of("Asia/Beirut")), now).single().id
            }
            compose.waitUntil(20_000L) {
                compose.onAllNodes(hasTestTag("predictive-card-$id")).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("predictive-card-$id").performScrollTo().assertIsDisplayed()
            val observed = org.ecangi.agent.iaaa.diag.Stamp.full(row.createdAt, ZoneId.of("Asia/Beirut"))
            compose.onNode(hasText(observed) and hasAnyAncestor(hasTestTag("predictive-card-$id")))
                .performScrollTo().assertIsDisplayed()
            compose.onNodeWithTag("predictive-dismiss-$id").performScrollTo().performClick()
            compose.waitUntil(20_000L) {
                compose.onAllNodes(hasTestTag("predictive-card-$id")).fetchSemanticsNodes().isEmpty()
            }
            val evidence = AndroidPredictiveEvidence(app)
            val beforeWithdrawal = evidence.revision()
            org.ecangi.agent.iaaa.radar.RadarRuntime.get(app).stop()
            assertNotEquals("a radar withdrawal must end a prepared alert", beforeWithdrawal, evidence.revision())
            val token = runtime.consent.value.token
            val again = runBlocking { requireNotNull(runtime.scan(registry, token, false)) }
            assertFalse(again.cards.any { it.id == id })
            assertEquals(PromiseStatus.OPEN, store.load().single { it.id == seed }.status)
            ScreenPolicy.stopAll(byOwner = true)
            assertTrue(runtime.consent.value.token.isEmpty())
            ScreenPolicy.resume(byOwner = true)
            assertNull(runBlocking { runtime.scan(registry, token, false) })
        } finally {
            ScreenPolicy.resume(byOwner = true)
            registry.setEnabled(PredictiveModule.ID, false)
            if (store.load().any { it.id == seed }) store.setStatus(seed, PromiseStatus.DISMISSED)
            if (createdFixtureKey) keys.clear()
        }
    }
    @Test fun frenchConsentIsExplicitAndDisablingCancelsLocalPeriodicWork() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val registry = ModuleRegistry.forApp(app)
        ScreenPolicy.resume(byOwner = true)
        assertTrue(registry.setEnabled(PredictiveModule.ID, true, confirmed = true))
        assertTrue(registry.setEnabled(InsightModule.ID, true, confirmed = true))
        ModelProviderFactory.modelOverride = { error("Unattended model access is forbidden") }
        val runtime = PredictiveRuntime.get(app)
        assertTrue(runtime.configure(registry, false, false, false))
        val config = android.content.res.Configuration(app.resources.configuration).apply {
            setLocale(java.util.Locale.FRENCH)
        }
        val localized = app.createConfigurationContext(config)
        val manager = androidx.work.WorkManager.getInstance(app)
        try {
            compose.setContent {
                androidx.compose.runtime.CompositionLocalProvider(
                    androidx.compose.ui.platform.LocalContext provides localized,
                    androidx.compose.ui.platform.LocalConfiguration provides config
                ) {
                    MaterialTheme { predictiveScreen(registry) {} }
                }
            }
            assertEquals("Intelligence prédictive", localized.getString(R.string.predictive_title))
            EmulatorEvidence.capture("01_localized_predictive_dialog")
            compose.onNodeWithText("Intelligence prédictive").assertIsDisplayed()
            compose.onNodeWithText(localized.getString(R.string.predictive_privacy)).assertIsDisplayed()
            assertFalse(runtime.consent.value.daily)
            compose.onNodeWithTag("predictive-radar").performClick()
            compose.onNodeWithTag("predictive-daily").performScrollTo().performClick()
            compose.onNodeWithTag("predictive-save").performScrollTo().performClick()
            compose.waitUntil(20_000L) {
                runtime.consent.value.daily && manager.getWorkInfosForUniqueWork(PredictiveWorker.WORK)
                    .get().any { !it.state.isFinished }
            }
            val old = runtime.consent.value.token
            assertTrue(registry.setEnabled(PredictiveModule.ID, false))
            compose.waitUntil(20_000L) {
                manager.getWorkInfosForUniqueWork(PredictiveWorker.WORK).get().none { !it.state.isFinished }
            }
            assertTrue(registry.setEnabled(PredictiveModule.ID, true, confirmed = true))
            assertFalse(runtime.consent.value.daily)
            assertNull(runBlocking { runtime.scan(registry, old, true) })
        } finally {
            registry.setEnabled(PredictiveModule.ID, false)
        }
    }
}

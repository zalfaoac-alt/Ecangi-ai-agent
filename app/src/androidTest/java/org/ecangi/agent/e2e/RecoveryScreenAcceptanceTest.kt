package org.ecangi.agent.e2e

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.cleanv2.components.recoveryScreen
import org.ecangi.agent.iaaa.deepmemory.Credential
import org.ecangi.agent.iaaa.deepmemory.RecoveryKeyring
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** The owner's own taps: create a code, type it back, and see that this alone is not called protection. */
@RunWith(AndroidJUnit4::class)
class RecoveryScreenAcceptanceTest : InstrumentationBase() {
    @get:Rule(order = 2) val compose = createComposeRule()
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext

    private fun clean() {
        app.getSharedPreferences("deepmemory", Context.MODE_PRIVATE).edit().remove("recovery_ring").commit()
        File(app.filesDir, "memory-backups").deleteRecursively()
    }
    @Before fun start() = clean()
    @After fun end() = clean()

    private fun await(tag: String) =
        compose.waitUntil(60_000) { compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }

    private fun verified() = RecoveryKeyring.of(app).state()?.verified.orEmpty()

    @Test fun aCodeIsShownOnceProvenByTypingItAndProtectionIsNotClaimedEarly() {
        compose.setContent { MaterialTheme { recoveryScreen(onDismiss = {}) } }
        await("recovery-partial")
        compose.onNodeWithTag("recovery-new-CODE_ONE").performScrollTo().performClick()
        await("recovery-code")
        val code = compose.onNodeWithTag("recovery-code").performScrollTo().assertIsDisplayed()
            .fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString("")
        assertTrue(code.startsWith("EAGLE-"))
        assertTrue(verified().isEmpty())
        compose.onNodeWithTag("recovery-secret").performScrollTo().performTextInput(code)
        compose.onNodeWithTag("recovery-check").performScrollTo().performClick()
        compose.waitUntil(60_000) { verified().isNotEmpty() }
        assertEquals(setOf(Credential.CODE_ONE), verified())
        compose.waitUntil(60_000) { compose.onAllNodes(hasTestTag("recovery-code")).fetchSemanticsNodes().isEmpty() }
        await("recovery-partial")
        assertFalse(compose.onAllNodes(hasTestTag("recovery-active")).fetchSemanticsNodes().isNotEmpty())
        val stored = app.getSharedPreferences("deepmemory", Context.MODE_PRIVATE).all.values.joinToString()
        assertFalse("the code is stored nowhere", stored.contains(code))
    }
}

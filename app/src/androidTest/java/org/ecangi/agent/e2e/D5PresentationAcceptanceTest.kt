package org.ecangi.agent.e2e

import android.content.res.Configuration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.ecangi.agent.R
import org.ecangi.agent.cleanv2.components.ChatEmptyState
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.cleanv2.components.ChatMessageItem
import org.ecangi.agent.cleanv2.components.EaglePalette
import org.ecangi.agent.cleanv2.components.ChatTopBar
import org.ecangi.agent.cleanv2.components.HomeVoiceClusterLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale

@RunWith(AndroidJUnit4::class)
class D5PresentationAcceptanceTest {
    @get:Rule(order = 1) val compose = createComposeRule()
    @get:Rule(order = 2) val failedFrames = ScreenshotOnFailure()

    private val locales = listOf(
        "en" to listOf("History", "New Chat", "Start a temporary chat (not saved)", "Memory", "Settings"),
        "ar" to listOf("سجل المحادثات", "محادثة جديدة", "بدء محادثة مؤقتة (لا تُحفظ)", "الذاكرة", "الإعدادات"),
        "fr" to listOf("Historique", "Nouvelle conversation", "Démarrer une conversation temporaire (non enregistrée)", "Mémoire", "Paramètres")
    )

    @androidx.compose.runtime.Composable
    private fun Environment(code: String, fontScale: Float, content: @androidx.compose.runtime.Composable () -> Unit) {
        val context = LocalContext.current
        val locale = Locale.forLanguageTag(code)
        val config = Configuration(context.resources.configuration).apply {
            setLocale(locale); setLayoutDirection(locale); this.fontScale = fontScale
        }
        CompositionLocalProvider(
            LocalContext provides context.createConfigurationContext(config),
            LocalConfiguration provides config,
            LocalLayoutDirection provides if (code == "ar") LayoutDirection.Rtl else LayoutDirection.Ltr,
            LocalDensity provides Density(LocalDensity.current.density, fontScale)
        ) { MaterialTheme(content = content) }
    }

    @Test fun topBarUsesLocalizedAccessibleActionsAndKeepsBusyGuards() {
        val sample = androidx.compose.runtime.mutableStateOf(locales.first())
        val busy = androidx.compose.runtime.mutableStateOf(false)
        val clicks = IntArray(5)
        compose.setContent {
            Environment(sample.value.first, 1f) {
                ChatTopBar({ clicks[0]++ }, { clicks[1]++ }, { clicks[2]++ },
                    { clicks[3]++ }, { clicks[4]++ }, busy = busy.value)
            }
        }
        for ((round, locale) in locales.withIndex()) {
            compose.runOnIdle { sample.value = locale; busy.value = false }
            for (label in locale.second) compose.onNodeWithContentDescription(label).assertIsDisplayed()
                .assertHasClickAction().performClick()
            compose.runOnIdle { assertTrue(clicks.all { it == round + 1 }); busy.value = true }
            locale.second.take(3).forEach { compose.onNodeWithContentDescription(it).assertIsNotEnabled() }
            locale.second.drop(3).forEach { compose.onNodeWithContentDescription(it).assertIsEnabled() }
        }
    }

    @Test fun homeClusterSeparatesControlsAtNarrowAndNormalWidthsInRtlAndLtr() {
        data class Case(val locale: String, val width: Int, val scale: Float, val sideBySide: Boolean)
        val cases = listOf(Case("en", 344, 1f, true), Case("ar", 344, 1f, true),
            Case("fr", 260, 1f, false), Case("ar", 344, 1.6f, false))
        val current = androidx.compose.runtime.mutableStateOf(cases.first())
        compose.setContent {
            val c = current.value
            Environment(c.locale, c.scale) {
                Box(Modifier.size(c.width.dp, 220.dp)) {
                    HomeVoiceClusterLayout(portrait = { m -> Box(m.size(98.dp).testTag("portrait-footprint")) }) {
                        Box(Modifier.size(100.dp).testTag("microphone-footprint"))
                    }
                }
            }
        }
        for (case in cases) {
            compose.runOnIdle { current.value = case }
            val portrait = compose.onNodeWithTag("portrait-footprint").getUnclippedBoundsInRoot()
            val mic = compose.onNodeWithTag("microphone-footprint").getUnclippedBoundsInRoot()
            if (!case.sideBySide) assertTrue(portrait.top >= mic.bottom)
            else if (case.locale == "ar") assertTrue(portrait.right <= mic.left)
            else assertTrue(portrait.left >= mic.right)
        }
    }

    @Test fun messageControlsExposeTranslatedAccessibilityActionsWithoutChangingTheirCallbacks() {
        val examples = listOf(
            "en" to listOf("Copy", "Edit and resend", "Listen", "Share", "Answer again"),
            "ar" to listOf("نسخ", "تعديل وإعادة إرسال", "استماع", "مشاركة", "إجابة مجددًا"),
            "fr" to listOf("Copier", "Modifier et renvoyer", "Écouter", "Partager", "Répondre à nouveau")
        )
        val selected = androidx.compose.runtime.mutableStateOf(examples.first())
        val actions = mutableListOf<String>()
        compose.setContent {
            Environment(selected.value.first, 1f) {
                Column {
                    ChatMessageItem(ChatMessage("user", "Fixture question"), {}, showTimestamp = false,
                        onEdit = { actions.add("edit") })
                    ChatMessageItem(ChatMessage("assistant", "Fixture reply"), { actions.add(it) }, showTimestamp = false,
                        onRegenerate = { actions.add("regenerate") })
                }
            }
        }
        for ((code, expected) in examples) {
            compose.runOnIdle { selected.value = code to expected; actions.clear() }
            compose.onAllNodesWithContentDescription(expected.first()).assertCountEquals(2)
            expected.drop(1).forEach { compose.onNodeWithContentDescription(it).assertIsDisplayed().assertHasClickAction() }
            listOf(expected[1], expected[2], expected[4]).forEach { compose.onNodeWithContentDescription(it).performClick() }
            compose.runOnIdle { assertEquals(listOf("edit", "Fixture reply", "regenerate"), actions) }
        }
    }

    @Test fun existingHomeTextColorsKeepContrastAcrossBothTileBackgroundStops() {
        for (background in listOf(EaglePalette.Navy, EaglePalette.Panel, EaglePalette.Raised, EaglePalette.WorkspaceGlow)) {
            for (foreground in listOf(EaglePalette.Ink, EaglePalette.Subtle, EaglePalette.Cyan)) {
                val ratio = (foreground.luminance() + .05f) / (background.luminance() + .05f)
                assertTrue("palette contrast $ratio for $foreground on $background", ratio >= 4.5f)
            }
        }
    }

    @Test fun narrowLargeTextHomeScrollsToFullTranslatedActions() {
        lateinit var labels: List<String>
        compose.setContent {
            Environment("fr", 1.65f) {
                val context = LocalContext.current
                labels = listOf(R.string.eagle_action_search, R.string.eagle_action_jobs,
                    R.string.eagle_action_quiz).map(context::getString)
                Box(Modifier.size(260.dp, 270.dp)) {
                    ChatEmptyState({}, {}, false, false, false, false, false) { modifier ->
                        Button(onClick = {}, modifier = modifier) { Text("Photos") }
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("eagle-command-home").performTouchInput { swipeUp() }
        for (label in labels) {
            compose.onNode(hasText(label) and hasClickAction()).performScrollTo().assertIsDisplayed()
            val bounds = compose.onNode(hasText(label) and hasClickAction()).getUnclippedBoundsInRoot()
            assertTrue(bounds.right - bounds.left >= 48.dp && bounds.bottom - bounds.top >= 48.dp)
            val layouts = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(label, useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
            val layout = layouts.single()
            // Android paragraph advances are fractional; the reported IntSize is rounded.
            // Require the final line and its characters inside the actual drawable text bounds.
            val lastOffset = layout.layoutInput.text.length - 1
            val lastGlyph = layout.getBoundingBox(lastOffset)
            assertTrue("ellipsized localized tile: $label", (0 until layout.lineCount).none(layout::isLineEllipsized))
            assertTrue("clipped localized tile: $label; size=${layout.size}, glyph=$lastGlyph, target=$bounds",
                !layout.didOverflowHeight && layout.getLineEnd(layout.lineCount - 1) == lastOffset + 1 &&
                lastGlyph.bottom <= layout.size.height + 1f &&
                (0 until layout.lineCount).all {
                    layout.getLineLeft(it) >= -1f && layout.getLineRight(it) <= layout.size.width + 1f
                })
        }
        EmulatorEvidence.begin("d5_narrow_large_text")
        EmulatorEvidence.capturePixels("french_home", compose.onRoot().captureToImage().asAndroidBitmap())
    }
}

package org.ecangi.agent.e2e

import android.app.LocaleManager
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.cleanv2.AppLanguage
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.cleanv2.components.EagleVisualTheme
import org.ecangi.agent.iaaa.diag.Diagnostics
import org.ecangi.agent.iaaa.diag.ExitHistory
import org.ecangi.agent.iaaa.perf.PaceDay
import org.ecangi.agent.iaaa.perf.PaceRules
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDate
import java.util.Locale

/** QA-08, QA-09: every screen is opened in Arabic and in French, and shows no words of another of his languages. */
@RunWith(AndroidJUnit4::class)
class ScreenLanguageAcceptanceTest {
    @get:Rule(order = 0) val noChoice = PhoneLanguageOnly()
    @get:Rule(order = 1) val compose = createAndroidComposeRule<ComponentActivity>()
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    private val before = Configuration(app.resources.configuration)
    private val defaultBefore = Locale.getDefault()

    @After fun asItWas() { speak(before, defaultBefore); incidents().forEach { it.delete() } }

    private fun incidents() = File(app.filesDir, "diag").listFiles().orEmpty().filter { it.name.startsWith("incidents.json") }

    /** A health screen with something to say: problems found by the real rules. */
    @Before fun problems() {
        incidents().forEach { it.delete() }
        val slow = PaceDay(cold = listOf(8_000, 9_000, 9_500))
        PaceRules.incidents(mapOf(LocalDate.now() to slow), LocalDate.now()).forEach { Diagnostics.store(app).record(it, Diagnostics.build) }
        Diagnostics.store(app).record(ExitHistory.incident(ExitHistory.Exit(9, 0, 1L, "", 0), ExitHistory.meaning(9)), Diagnostics.build)
    }

    private val arabicLetter = Regex("[\\u0621-\\u064A]")
    /** Three words or more; names of services and file formats are shorter and stay as they are. */
    private val sentence = Regex("[A-Za-zÀ-ÿ]{2,}(?:[ '’][A-Za-zÀ-ÿ]+){2,}")

    @Test fun everyScreenInFrenchHasNoArabicAndNoEnglish() {
        val french = Shown("fr", ChatSession("a", "Contrat", listOf(ChatMessage("user", "Quelle durée ?", 1L),
            ChatMessage("assistant", "Une année.", 2L)), 2L), "texte")
        val english = Shown("en", french.chat, "texte")
        val (inFrench, inEnglish) = walk(listOf(french, english))
        val foreign = inFrench.filter { (_, text) -> arabicLetter.containsMatchIn(text) || sentence.containsMatchIn(text) && text in inEnglish.map { it.second } }
        assertEquals(foreign.joinToString("\n"), 0, foreign.size)
        assertTrue("read ${inFrench.size}", inFrench.count { sentence.containsMatchIn(it.second) } > LEAST)
    }

    @Test fun everyScreenInArabicSpeaksArabic() {
        val arabic = Shown("ar", ChatSession("a", "عقد", listOf(ChatMessage("user", "ما الفرق؟", 1L),
            ChatMessage("assistant", "الأول **سنوي**.", 2L)), 2L), "نص")
        val words = walk(listOf(arabic)).single()
        val foreign = words.filter { (_, text) -> !arabicLetter.containsMatchIn(text) && sentence.containsMatchIn(text) }
        assertEquals(foreign.joinToString("\n"), 0, foreign.size)
        assertTrue("read ${words.size}", words.count { arabicLetter.containsMatchIn(it.second) } > LEAST)
    }

    private class Shown(val language: String, val chat: ChatSession, val typed: String)

    /** What his choice of a language does: Eagle's own screens and everything they ask the phone for follow it. */
    @Suppress("DEPRECATION")
    private fun speak(config: Configuration, locale: Locale) {
        Locale.setDefault(locale)
        // A dialog asks the screen it stands on, not the composition: the screen speaks the language too, as it does on a phone.
        listOf(app.resources, compose.activity.resources).forEach { it.updateConfiguration(config, it.displayMetrics) }
    }

    /** For each language, the words of every screen with the name of the screen they stand on. */
    private fun walk(all: List<Shown>): List<List<Pair<String, String>>> {
        val at = mutableStateOf(0 to 0)
        val screens = all.map { EveryScreen.of(it.language, it.chat, it.typed) }
        val configs = all.map { one -> Configuration(before).apply { setLocale(Locale.forLanguageTag(one.language)) } }
        speak(configs[0], Locale.forLanguageTag(all[0].language))
        compose.setContent {
            val (language, screen) = at.value
            val way = if (all[language].language == "ar") LayoutDirection.Rtl else LayoutDirection.Ltr
            CompositionLocalProvider(LocalConfiguration provides configs[language], LocalLayoutDirection provides way,
                LocalContext provides compose.activity.createConfigurationContext(configs[language]),
                LocalActivityResultRegistryOwner provides compose.activity,
                LocalOnBackPressedDispatcherOwner provides compose.activity) {
                EagleVisualTheme { key(at.value) { screens[language][screen].second() } }
            }
        }
        val names = AppLanguage.ORDER.map(AppLanguage::label)   // each language is written in its own letters, in any language
        return all.indices.map { language ->
            speak(configs[language], Locale.forLanguageTag(all[language].language))
            screens[language].indices.flatMap { screen ->
                at.value = language to screen
                compose.waitForIdle()
                val title = screens[language][screen].first
                EmulatorEvidence.capture(all[language].language + "_" + title.replace(' ', '_'), title in EveryScreen.SECRET)
                compose.onAllNodes(isRoot()).fetchSemanticsNodes().flatMap(::words)
                    .filter { word -> names.none { it in word } }.map { title to it }
            }
        }
    }

    private fun words(node: SemanticsNode): List<String> =
        node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
            node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() +
            listOfNotNull(node.config.getOrNull(SemanticsProperties.StateDescription)) + node.children.flatMap(::words)

    private companion object {
        const val LEAST = 60
    }
}

/** An earlier test may have left Eagle with a language of its own; the test speaks for his choice, so none is kept. */
class PhoneLanguageOnly : ExternalResource() {
    private val manager = if (Build.VERSION.SDK_INT < 33) null
        else InstrumentationRegistry.getInstrumentation().targetContext.getSystemService(LocaleManager::class.java)
    private var before: LocaleList? = null

    override fun before() {
        if (Build.VERSION.SDK_INT >= 33) manager?.let { before = it.applicationLocales; it.applicationLocales = LocaleList.getEmptyLocaleList() }
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
    }

    override fun after() {
        if (Build.VERSION.SDK_INT >= 33) before?.let { manager?.applicationLocales = it }
    }
}

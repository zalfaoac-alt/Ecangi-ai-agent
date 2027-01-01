package org.ecangi.agent.cleanv2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class UiWordsTest {
    private val arabicLetter = Regex("[\\u0621-\\u064A]")
    private val latinWord = Regex("[A-Za-z]{2,}")

    @Test fun eachScreenTextComesInTheChosenLanguageOnly() {
        assertEquals("الذاكرة", speaking("ar-LB") { tr("الذاكرة") })
        assertEquals("Memory", speaking("en-US") { tr("الذاكرة") })
        assertEquals("Mémoire", speaking("fr-FR") { tr("الذاكرة") })
        assertEquals("Memory", speaking("de") { tr("الذاكرة") })
    }

    @Test fun valuesGoToTheirPlacesAndAreNeverReadAsPlaces() {
        assertEquals("What it remembers (12)", speaking("en") { tr("ما يتذكره (%s)", 12) })
        assertEquals("a %s b c", UiWords.fill("a %s b %s", listOf("%s", "c")))
        assertEquals("100% ", UiWords.fill("100% %s", listOf(null)))
    }

    @Test fun anUnknownTextStaysAsWritten() =
        assertEquals("نص غير موجود", speaking("en") { tr("نص غير موجود") })

    @Test fun everyRowIsCompleteAndKeepsItsPlaces() {
        assertTrue(UiWords.table.size > 250)
        UiWords.table.forEach { (arabic, others) ->
            listOf(others.first, others.second).forEach { text ->
                assertTrue("empty: $arabic", text.isNotBlank())
                assertFalse("Arabic left in: $text", arabicLetter.containsMatchIn(text))
                assertEquals(arabic, arabic.split("%s").size, text.split("%s").size)
            }
            assertFalse("two languages in: $arabic", arabic.contains(" / ") &&
                latinWord.containsMatchIn(arabic.substringAfter(" / ")) && !arabic.contains("ChatGPT / "))
        }
    }

    /** The converted screens may hold no Arabic text outside the dictionary, and every tr() text must be in it. */
    @Test fun noScreenTextIsLeftOutsideTheDictionary() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "src/main/java/org/ecangi/agent/cleanv2") }.first { it.isDirectory }
        val literal = Regex("(\\btr\\(\\s*)?\"((?:[^\"\\\\\\n]|\\\\.)*)\"")
        CONVERTED.forEach { name ->
            val code = File(root, name).readLines().filterNot {
                it.trim().startsWith("*") || it.trim().startsWith("/*") }
                .joinToString("\n") { it.substringBefore(" // ") }
            literal.findAll(code).filter { arabicLetter.containsMatchIn(it.groupValues[2]) }.forEach { found ->
                val text = found.groupValues[2].replace("\\n", "\n")
                assertTrue("$name: outside tr(): $text", found.groupValues[1].isNotEmpty())
                assertTrue("$name: not in the dictionary: $text", text in UiWords.table)
            }
        }
    }

    /** The opportunity radar writes Arabic and French beside each call; its English must be in the dictionary. */
    @Test fun everyRadarTextHasEnglish() {
        val folder = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "src/main/java/org/ecangi/agent/iaaa/radar") }.first { it.isDirectory }
        val call = Regex("radarText\\(\\s*\\w+,\\s*\"([^\"]*)\"")
        val texts = folder.listFiles().orEmpty().flatMap { file ->
            call.findAll(file.readText()).map { it.groupValues[1] } }
        assertTrue(texts.size > 90)
        texts.forEach { assertTrue(it, it in UiWords.table) }
        assertEquals("Opportunity radar", speaking("en") { UiWords.translate("رادار الفرص", "en") })
    }

    /** LNG-09: any text asked from the dictionary, anywhere in Eagle, has its English and French there. */
    @Test fun everyDictionaryCallInTheAppHasItsRow() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "src/main/java/org/ecangi/agent") }.first { it.isDirectory }
        val joined = Regex("\"\\s*\\+\\s*\\n\\s*\"")
        val call = Regex("\\b(?:tr\\(|words\\((?:arabic|true|false),|latin\\()\\s*\"((?:[^\"\\\\\\n]|\\\\.)*)\"")
        val missing = root.walk().filter { it.extension == "kt" }.flatMap { file ->
            call.findAll(joined.replace(file.readText(), "")).map { it.groupValues[1].replace("\\n", "\n") }
        }.filter { arabicLetter.containsMatchIn(it) && it !in UiWords.table }.toList()
        assertEquals(emptyList<String>(), missing)
    }

    @Test fun aLatinScreenGetsFrenchOnlyWhenEagleSpeaksFrench() {
        assertEquals("مفتاح Exa", speaking("fr") { words(true, "مفتاح %s", "Exa") })
        assertEquals("Exa API key", speaking("en") { words(false, "مفتاح %s", "Exa") })
        assertEquals("Clé API Exa", speaking("fr") { words(false, "مفتاح %s", "Exa") })
        assertEquals("Projets", speaking("fr") { latin("المشاريع", "Projects") })
        assertEquals("new", speaking("fr") { latin("ليس في القاموس", "new") })
    }

    private companion object {
        val CONVERTED = listOf("DeepMemoryScreen", "ModulesScreen", "LongTasksPanel", "Dialogs", "BackgroundTasksPanel",
            "ProposalsScreen", "McpToolsScreen", "ChatMessageItem", "HealthDialog", "HistoryDialog",
            "MissedRemindersDialog", "ChatInputBar", "UsageCard", "OutputFileCard", "AttachmentViews", "ChatTopBar",
            "ThemeChoice",
            "VisualBlocks", "PictureZoom", "ChatFind", "ChatProjects", "MemorySwitchRow",
            "NotificationBar", "DrawerChoices", "IntakeState", "FileViewer",
            "AnswerVersionSwitch", "LinkCare", "DataPlaces", "FormatChoice")
            .map { "components/$it.kt" } + listOf("ExportLauncher.kt", "McpReceipt.kt", "CouncilReceipt.kt",
            "TemporaryChat.kt", "AppLock.kt", "ChatExport.kt", "FileIntake.kt", "../iaaa/UsageLedger.kt")
    }
}

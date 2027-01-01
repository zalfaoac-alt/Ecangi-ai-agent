package org.ecangi.agent.audit

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.cleanv2.ChatLeftovers
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.FileScope
import org.ecangi.agent.cleanv2.VisionReading
import org.ecangi.agent.cleanv2.components.CalculatorSpec
import org.ecangi.agent.cleanv2.components.ChartSpec
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.cleanv2.components.FormSpec
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ToolAuthorization
import org.ecangi.agent.iaaa.composio.GmailPrivacyMask
import org.ecangi.agent.iaaa.deepmemory.ChatProject
import org.ecangi.agent.iaaa.deepmemory.FactStore
import org.ecangi.agent.iaaa.deepmemory.RecoveryCode
import org.ecangi.agent.iaaa.deepmemory.SecretFilter
import org.ecangi.agent.iaaa.documents.DocumentChange
import org.ecangi.agent.iaaa.documents.DocumentChanges
import org.ecangi.agent.iaaa.documents.DocumentEdit
import org.ecangi.agent.iaaa.documents.DocumentFiles
import org.ecangi.agent.iaaa.documents.DocumentRequest
import org.ecangi.agent.iaaa.documents.DocumentSource
import org.ecangi.agent.iaaa.documents.SheetFormula
import org.ecangi.agent.iaaa.governance.OutboundPolicy
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.ecangi.agent.iaaa.photos.PhotoVisionApproval
import org.ecangi.agent.iaaa.provider.ProviderCatalog
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.math.BigDecimal

/**
 * The failures Dot found at 63accf68503f7915725bbbe3e7fabfbc01fbe766, one test each with his own values. The file uses
 * only
 * what that version has too, so it can be run there (every test fails) and here (every test passes).
 */
class DotRound63accf68Test {
    @get:Rule val tmp = TemporaryFolder()
    private val card = "4111 1111 1111 1111"

    // SEC-R01, SEC-R02, PRC-R01
    @Test fun overlappingSecretsAreHiddenToTheEnd() = assertFalse("1111" in SecretFilter.mask("password: $card"))

    @Test fun aNamedTokenDoesNotReachSearch() = assertFalse(
        "5831" in OutboundPolicy.forSearch("weather access_token: fixture-opaque-auth-5831"))

    @Test fun aRecoveryCodeDoesNotReachSearch() = RecoveryCode.create().let { code ->
        assertFalse(code in OutboundPolicy.forSearch("Explain this recovery code $code")) }

    @Test fun aPasswordInAnyLanguageDoesNotReachSearch() =
        assertFalse("9437" in OutboundPolicy.forSearch("weather 密码：fixture-secret-9437"))

    @Test fun aCardInArabicDigitsIsHiddenInMail() =
        assertFalse("٤١١١" in GmailPrivacyMask.mask("رقم البطاقة ٤١١١ ١١١١ ١١١١ ١١١١"))

    @Test fun aCodeInArabicDigitsIsHiddenInMail() = assertFalse("١٢٣٤٥٦" in GmailPrivacyMask.mask("رمز التحقق: ١٢٣٤٥٦"))

    // MEM-R01, MEM-R02, MEM-R03
    private fun store(name: String) = FactStore(File(tmp.root, name))

    @Test fun aNewerGuessDoesNotReplaceWhatHeConfirmed() {
        val a = store("a"); val b = store("b")
        val f = a.add("Fixture city A", FactStore.Kind.FACT, now = 1)!!
        b.mergeFrom(a.toJson())
        assertTrue(a.confirm(f.id, now = 2))
        b.update(f.id, "Fixture city B", source = "model", now = 3, byOwner = false)
        a.mergeFrom(b.toJson())
        assertEquals("Fixture city A", a.get(f.id)!!.text)
        assertEquals(FactStore.Status.CONFIRMED, a.get(f.id)!!.status)
    }

    @Test fun theSameWordsOfTwoProjectsStayTwoFacts() {
        val a = store("project-a"); val b = store("project-b")
        a.add("Synthetic research uses cedar", FactStore.Kind.FACT, project = "Alpha", now = 1)
        val incoming = b.add("Synthetic research uses cedar", FactStore.Kind.FACT, project = "Beta", now = 2)!!
        a.mergeFrom(b.toJson())
        assertTrue(ChatProject.knownIn(a.all(), "Beta").any { it.id == incoming.id && it.project == "Beta" })
    }

    @Test fun whatHeConfirmedOnTheOtherPhoneStaysConfirmed() {
        val a = store("provisional"); val b = store("confirmed")
        a.add("Synthetic fixture prefers tea", FactStore.Kind.FACT, now = 1)
        b.add("Synthetic fixture prefers tea", FactStore.Kind.FACT, status = FactStore.Status.CONFIRMED,
            source = "owner", now = 2)
        a.mergeFrom(b.toJson())
        assertEquals(listOf(FactStore.Status.CONFIRMED), a.all().map { it.status })
    }

    // CHT-07, ATT-25
    @Test fun aListThatCannotBeReadIsNotWrittenOver() {
        var disk = "damaged"
        assertFalse(ChatLeftovers({ disk }, { disk = it;
            true }).expect(listOf(ChatSession("a", "t", listOf(ChatMessage("user", "x", 7L)), 7L))))
        assertEquals("damaged", disk)
    }

    @Test fun anotherFileNameIsNoPermission() = runBlocking {
        val chats = listOf(ChatSession("b", "b", listOf(ChatMessage("user", "x", 1L, attachment = "plan.pdf")), 1L,
            project = "Work"))
        for (said in listOf("Open plan.pdf.bak", "Open plan.pdf-old", "Open plan.pdf_copy")) assertFalse(said,
            withContext(ChatProject("") + PhoneIntents.Owner(said)) { FileScope.permits("plan.pdf") { chats } })
    }

    // ART-03, ART-16, ART-15/17
    private fun cell(formula: String) = (SheetFormula.computed(listOf(listOf<Any>(SheetFormula.of(formula, false))))
        .single().single() as SheetFormula).value

    @Test fun aTinyResultIsNotZero() = assertEquals(0, BigDecimal("0.0000000000001").compareTo(cell("0.0000000000001")))

    @Test fun aBrokenFormulaInTheOtherSideOfIfIsRefused() {
        assertThrows(IllegalArgumentException::class.java) { cell("IF(1,2,1+)") }
    }

    @Test fun anUnknownSheetChangesNothing() {
        val source = DocumentSource("xlsx", "T", JSONObject("""{"rows":[[1]]}"""))
        val change = DocumentChange.parse(JSONArray("""[{"op":"set_cell","sheet":"not present","cell":"A1","value":99}]"""))
        assertThrows(IllegalArgumentException::class.java) { DocumentEdit.apply(source, change) }
    }

    @Test fun aDraftWhoseNoteCouldNotBeSavedIsNotListedAsFinal() {
        val files = DocumentFiles(tmp.root, { file, _, _ -> file.writeText("%PDF"); 1 }, { 1 })
        File(files.authored(), ".source").writeText("in the way")
        val changes = DocumentChanges(files)
        changes.create(DocumentRequest.parse(JSONObject("""{"format":"docx","title":"Offer","status":"draft",
            "content":{"blocks":[{"type":"paragraph","text":"Price 100"}]}}""")), {})
        assertTrue(changes.open("").getJSONArray("documents").getJSONObject(0).optBoolean("draft"))
    }

    // VIS-02, 04, 06, 12, 13, 16
    private fun chart(type: String, values: String) = ChartSpec.parse("""{"type":"$type","labels":["a","b"],"values":$values}""")

    @Test fun veryLargePartsStillMakeAWhole() = assertEquals(listOf(0.5f, 0.5f),
        chart("pie", "[1e308,1e308]")!!.shares())

    @Test fun aVeryWideScaleStaysANumber() = assertEquals(listOf(0f, 1f), chart("bar", "[-1e308,1e308]")!!.fractions())

    @Test fun aKindThatEagleCannotDrawIsNotDrawnAsBars() = assertNull(chart("scatter", "[1,2]"))

    @Test fun aSmallNumberIsNotShownAsZero() = assertFalse(ChartSpec.shown(0.001).all { it == '0' || it == '.' })

    @Test fun aSmallResultIsNotShownAsZero() = assertEquals("0.00001", CalculatorSpec.parse(
        """{"inputs":[{"name":"x","value":"1"}],"results":[{"label":"r","formula":"x/100000"}]}""")!!.compute(listOf("1")).single())

    @Test fun aTitleThatAsksForAPasswordMakesNoForm() =
        assertNull(FormSpec.parse("""{"title":"Enter your password","fields":[{"label":"Value","type":"text"}]}"""))

    // IMG-01, IMG-06
    @Test fun theEndOfALongQuestionIsSent() = assertTrue("compare only the two red totals" in VisionReading.body(
        listOf(VisionReading.Shot("a.jpg", listOf(byteArrayOf(1)))),
        "x".repeat(2050) + " compare only the two red totals").toString())

    @Test fun thePiecesOfTwoPhotosAreTold() = runBlocking {
        val yes = object : ToolAuthorization { override suspend fun approved(call: NativeToolCall,
            arguments: JSONObject) = true }
        fun photo(id: Long, vararg rest: Byte) = PhotoVisionApproval.Photo(id, "private$id.jpg", "", byteArrayOf(1),
            rest.map { byteArrayOf(it) })
        val body = PhotoVisionApproval(yes).send(listOf(photo(1, 2, 3), photo(2)), "Compare", { false }) { it }!!
        val parts = JSONObject(body).getJSONArray("contents").getJSONObject(0).getJSONArray("parts")
        val told = (0 until parts.length()).map { parts.getJSONObject(it) }.map {
            if (it.has("text")) "T" else "P" }.joinToString("")
        assertEquals("TTPPPTP", told)
        assertFalse("the names of his photos stay here", "private1" in body)
    }

    // MOD-R01
    @Test fun aPriceTooSmallForTheMachineIsNotFree() = assertFalse(ProviderCatalog.parse(
        """{"data":[{"id":"fixture/model:free","pricing":{"prompt":"1e-400","completion":"0"}}]}""", true).single().free)

    @Test fun aBrokenContextLengthIsNotMadeUp() =
        assertNull(ProviderCatalog.parse("""{"data":[{"id":"fixture/model","context_length":4096.75}]}""").single().context)
}

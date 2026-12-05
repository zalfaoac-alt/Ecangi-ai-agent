package org.ecangi.agent.iaaa.documents

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.cleanv2.SessionToolApproval
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.governance.ActionGate
import org.ecangi.agent.iaaa.modules.ModuleRisk
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DocumentsModuleTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun module() = DocumentsModule(DocumentFiles(tmp.root,
        { file, _, _ -> file.writeText("Broken PDF"); 1 }, { 1 }))

    @Test fun moduleAdvertisesReversibleCreationAndShowsTheApprovalPreview() {
        val module = module()
        assertEquals("documents", module.id)
        assertEquals(ModuleRisk.LOW, module.risk)
        assertEquals(ToolPermission.APPROVAL_REQUIRED, module.toolPermissions["create_document"])
        assertEquals(ActionGate.Category.DEVICE_REVERSIBLE, ActionGate.categoryOf("create_document"))
        val args = JSONObject("""{"format":"md","title":"ملاحظات","content":{"blocks":[]}}""")
        val preview = DocumentsModule.approvalPreview("create_document")!!.preview(args)
        assertEquals("ملاحظات (md)", preview.target)
        assertTrue(preview.text.contains("\"blocks\""))
    }

    @Test fun documentModuleDoesNotAuthorizeContentBeyondWhatTheDialogCanShow() = runBlocking {
        val paragraph = org.json.JSONArray().put(JSONObject().put("type", "paragraph")
            .put("text", "a".repeat(SessionToolApproval.PREVIEW_LIMIT) + " unique final words"))
        val args = JSONObject().put("format", "md").put("title", "Fixture")
            .put("content", JSONObject().put("blocks", paragraph))
        val gate = SessionToolApproval(toolLookup = { DocumentsModule.approvalPreview(it) })
        val result = async(start = CoroutineStart.UNDISPATCHED) {
            gate.approved(NativeToolCall("fixture", "create_document", args.toString()), args)
        }
        gate.pending.value?.let { gate.decide(it.id, true) }
        assertFalse(result.await())
        assertNull(gate.pending.value)
    }

    @Test fun toolReportsProofOnlyAfterTheFileWasReopenedSuccessfully() = runBlocking {
        val tool = module().tools.single()
        val args = JSONObject("""{"format":"html","title":"Garden","content":{"blocks":[{"type":"paragraph","text":"Mint"}]}}""")
        val ok = JSONObject(tool.execute(args))
        assertTrue(ok.getBoolean("saved"))
        assertTrue(ok.getBoolean("verified"))
        assertTrue(ok.getLong("bytes") > 0)
        assertEquals("created/Garden.html", ok.getString("file"))
        val failed = JSONObject(tool.execute(args.put("format", "pdf")))
        assertFalse(failed.getBoolean("saved"))
        assertFalse(failed.getBoolean("verified"))
        assertTrue(failed.getJSONArray("checks").length() > 0)
    }

    @Test fun explicitWritingAndApprovalAreRequiredAndInquiryCannotReuseEarlierPermission() {
        val asks = listOf("اعملي ملف Excel", "Please draft an HTML report", "Fais-moi un tableau")
        val denies = listOf("لا تعمل ملف", "don't make a report", "Ne fais pas de document", "شو يعني PDF؟",
            "Make sure not to create a report", "Create no PDF", "Write about Word", "Can you tell me how to create a file?")
        for (text in asks) {
            assertTrue(text, PhoneIntents.ownerAsked("create_document", PhoneIntents.Owner(text)))
            assertTrue(text, ActionGate.decide(ActionGate.Request("create_document", text, "", true, false)).allowed)
        }
        for (text in denies) {
            assertFalse(text, PhoneIntents.ownerAsked("create_document", PhoneIntents.Owner(text, asks.first())))
        }
        assertFalse(ActionGate.decide(ActionGate.Request("create_document", asks.first(), "", false, false)).allowed)
        assertFalse(ActionGate.decide(ActionGate.Request("create_document", asks.first(), "", true, true)).allowed)
    }
}

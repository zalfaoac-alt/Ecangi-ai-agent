package org.ecangi.agent.iaaa.execution

import org.ecangi.agent.iaaa.execution.TaskMachine.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.json.JSONObject
import org.junit.Test

class StepVerifierTest {
    @Test fun aMemorySaveIsProvenOnlyByTheStoredEntryId() {
        assertEquals(StepVerifier.Status.VERIFIED, StepVerifier.verify("remember", true, """{"status":"saved","id":"e1","key":"car"}""").status)
        assertEquals(StepVerifier.Status.EXECUTED, StepVerifier.verify("remember", true, """{"status":"saved"}""").status)
        assertFalse(StepVerifier.verify("remember", true, """{"status":"error","reason":"temporary chat"}""").ok)
    }

    @Test fun failuresRefusalsAndEmptyOutputAreNeverDone() {
        assertFalse(StepVerifier.verify("web_search", false, "boom").ok)
        assertFalse(StepVerifier.verify("web_search", true, "TOOL_FAILED:IOException").ok)
        assertFalse(StepVerifier.verify("set_alarm", true, "").ok)
        assertFalse(StepVerifier.verify("set_alarm", true, """{"ok":false,"code":"PERMISSION_DENIED","reason":"x"}""").ok)
    }

    @Test fun eachToolIsJudgedByItsOwnOutput() {
        assertTrue(StepVerifier.verify("web_search", true, """{"results":[{"url":"https://a.b"}]}""").ok)
        assertFalse(StepVerifier.verify("web_search", true, """{"results":[]}""").ok)
        assertTrue(StepVerifier.verify("read_web_page", true, """{"sourceId":"s1","text":"..."}""").ok)
        assertFalse(StepVerifier.verify("read_web_page", true, """{"error":"blocked"}""").ok)
        assertTrue(StepVerifier.verify("arithmetic", true, """{"result":42}""").ok)
        assertTrue(StepVerifier.verify("save_to_file", true, """{"saved":true,"filename":"phones.md","bytes":40,"readBack":true}""").ok)
        assertFalse(StepVerifier.verify("read_web_page", true, """{"httpCode":403,"sourceId":null,"text":""}""").ok)
        assertFalse(StepVerifier.verify("save_to_file", true, "I wrote it").ok)       // no confirmation from the tool
        assertFalse(StepVerifier.verify("set_alarm", true, """{"error":"no clock app"}""").ok)
    }

    @Test fun anEmptyLoadedTaskIsNeitherVerifiedNorCompleted() {
        val empty = ExecutionStore.Task("fixture", "goal", "owner", State.VERIFYING, emptyList())
        assertFalse(StepVerifier.allVerified(empty))
        assertFalse(StepVerifier.allDone(empty))
    }

    @Test fun theReportMarksWhatWasCheckedAndWhatWasNot() {
        val s = listOf(ExecutionStore.Step("1", "ابحث", "web_search", "{}", "c", ExecutionStore.StepState.DONE,
            verified = true),
            ExecutionStore.Step("2", "احفظ", "save_to_file", "{}", "c", ExecutionStore.StepState.FAILED,
            verified = false))
        val t = ExecutionStore.Task("t", "مقارنة", "o", State.VERIFYING, s)
        assertFalse(StepVerifier.allVerified(t))
        val r = StepVerifier.report(t)
        assertTrue(r.contains("✓ 1. ابحث")); assertTrue(r.contains("✗ 2. احفظ"))
        assertTrue(StepVerifier.allVerified(t.copy(steps = s.map {
            it.copy(state = ExecutionStore.StepState.DONE, verified = true) })))
    }

    /** GPT audit T5-003/004/005 (2026-11-28). */
    @Test fun aNumberSomewhereIsNotAResult() {
        assertFalse(StepVerifier.verify("arithmetic", true, "Error at position 5").ok)
        assertFalse(StepVerifier.verify("arithmetic", true, """{"error":"division by zero","result":0}""").ok)
        assertTrue(StepVerifier.verify("arithmetic", true, """{"result":"12.5"}""").ok)
    }

    @Test fun aSaveCountsOnlyWhenReadBack() {
        assertFalse(StepVerifier.verify("save_to_file", true, """{"saved":true,"filename":"a.txt"}""").ok)
        assertFalse(StepVerifier.verify("save_to_file", true, """{"saved":true,"filename":"a.txt","bytes":9,"readBack":false}""").ok)
        assertFalse(StepVerifier.verify("save_to_file", true, """{"saved":true,"filename":"a.txt","bytes":0,"readBack":true}""").ok)
    }

    @Test fun aPdfWithPagesIsNotProofOfTheRequestedText() {
        val outcome = """{"saved":true,"filename":"a.pdf","readBack":true,"bytes":83}"""
        assertEquals(StepVerifier.Status.EXECUTED, StepVerifier.verify("save_to_file", true, outcome).status)
        val plan = org.json.JSONObject("""{"filename":"a.pdf","content":"Test content"}""")
        assertFalse(StepVerifier.verify("save_to_file", true, outcome, plan).verified)
    }

    @Test fun legacyPhotoMoveCountsAloneAreNotVerification() {
        assertFalse(StepVerifier.verify("photos_move", true, """{"moved":100,"requested":100}""").verified)
        assertFalse(StepVerifier.verify("photos_move", true, """{"moved":0,"already_at_destination":0,"unconfirmed":3,"requested":3,"destination_read_back":true}""").ok)
        assertEquals(StepVerifier.Status.EXECUTED, StepVerifier.verify("photos_move", true, """{"moved":0,"already_at_destination":3,"unconfirmed":0,"requested":3,"destination_read_back":true}""").status)
    }

    @Test fun oneOfAHundredIsPartialNotVerified() {
        val v = StepVerifier.verify("photos_move", true, """{"moved":1,"already_at_destination":0,"unconfirmed":99,"requested":100,"destination_read_back":true,"album":"Trip"}""")
        assertEquals(StepVerifier.Status.PARTIAL, v.status); assertFalse(v.verified);
            assertTrue(v.reason.contains("1 of 100"))
        assertEquals(StepVerifier.Status.EXECUTED, StepVerifier.verify("photos_move", true, """{"moved":100,"already_at_destination":0,"unconfirmed":0,"requested":100,"destination_read_back":true}""").status)
        assertEquals(StepVerifier.Status.UNCONFIRMED, StepVerifier.verify("photos_copy", true, """{"copied":3}""").status)
    }
    @Test fun samePhotoCountCannotVerifyDifferentPhotosOrDestination() {
        val args = JSONObject("""{"ids":[91,92],"album":"Fixture"}""")
        val receipt = org.ecangi.agent.iaaa.photos.PhotoMoveReceipt.Batch(2, 2, 0, 0)
        fun bound(album: String, idList: String): String {
            val expected = java.security.MessageDigest.getInstance("SHA-256")
                .digest(idList.toByteArray()).joinToString("") { "%02x".format(it) }
            return JSONObject(receipt.json(album)).put("requested_ids_sha256", expected).toString()
        }
        assertEquals(StepVerifier.Status.UNCONFIRMED, StepVerifier.verify("photos_move", true,
            receipt.json("Fixture"), args).status)
        assertEquals(StepVerifier.Status.UNCONFIRMED, StepVerifier.verify("photos_move", true,
            bound("Fixture", "91,93"), args).status)
        assertEquals(StepVerifier.Status.UNCONFIRMED, StepVerifier.verify("photos_move", true,
            bound("Another", "91,92"), args).status)
        assertEquals(StepVerifier.Status.VERIFIED, StepVerifier.verify("photos_move", true,
            bound("Fixture", "91,92"), args).status)
    }
    @Test fun batchPhotoReceiptsMustMatchEveryRequestedId() {
        val args = JSONObject("""{"ids":[1,2],"album":"Fixture"}""")
        val full = """{"requested":2,"copied":2,"album":"Fixture","items":[{"id":1,"status":"VERIFIED","new_id":10},{"id":2,"status":"VERIFIED","new_id":11}]}"""
        assertEquals(StepVerifier.Status.VERIFIED, StepVerifier.verify("photos_copy", true, full, args).status)
        assertEquals(StepVerifier.Status.UNCONFIRMED, StepVerifier.verify("photos_copy", true, full, JSONObject("""{"ids":[1,3],"album":"Fixture"}""")).status)
        val partial = """{"requested":2,"trashed":1,"items":[{"id":1,"status":"VERIFIED"},{"id":2,"status":"UNCONFIRMED"}]}"""
        assertEquals(StepVerifier.Status.PARTIAL, StepVerifier.verify("photos_trash", true, partial, args).status)
        assertEquals(StepVerifier.Status.UNCONFIRMED, StepVerifier.verify("photos_restore", true, """{"restored":2,"requested":2}""", args).status)
    }

    @Test fun photoEditDoesNotClaimTransformationProofFromNewIdAlone() {
        assertEquals(StepVerifier.Status.UNCONFIRMED, StepVerifier.verify("photos_edit", true, """{"new_id":3}""").status)
        val receipt = """{"new_id":3,"source_id":1,"readback":true,"resolution_reduced_for_memory":true}"""
        assertEquals(StepVerifier.Status.PARTIAL, StepVerifier.verify("photos_edit", true, receipt, JSONObject("""{"id":1}""")).status)
    }

    @Test fun fractionalAndStringPhotoReceiptsAreNotProof() {
        val args = JSONObject("""{"ids":[1],"album":"Fixture"}""")
        val receipt = JSONObject("""{"requested":1,"copied":1,"album":"Fixture","items":[{"id":1,"status":"VERIFIED","new_id":10}]}""")
        assertEquals(StepVerifier.Status.VERIFIED, StepVerifier.verify("photos_copy", true, receipt.toString(),
            args).status)
        fun rejects() = assertEquals(StepVerifier.Status.UNCONFIRMED,
            StepVerifier.verify("photos_copy", true, receipt.toString(), args).status)
        val item = receipt.getJSONArray("items").getJSONObject(0)
        item.put("id", 1.5); rejects()
        item.put("id", 1); item.put("new_id", 10.5); rejects()
        item.put("new_id", 10); receipt.put("copied", "1"); rejects()
        receipt.put("copied", 1); receipt.put("requested", 1.5); rejects()
        assertEquals(StepVerifier.Status.UNCONFIRMED, StepVerifier.verify("photos_edit", true,
            """{"source_id":1.5,"new_id":3,"readback":true}""", JSONObject("""{"id":1}""")).status)
        assertEquals(StepVerifier.Status.UNCONFIRMED, StepVerifier.verify("photos_edit", true,
            """{"source_id":1,"new_id":3,"readback":true}""", JSONObject("""{"id":"1"}""")).status)
    }


    @Test fun labReceiptVerifiesOnlyExactReadBackNeverAnAppliedSetting() {
        val receipt = JSONObject().put("ok", true).put("readBack", true).put("applied", false)
            .put("scope", "SYNTHETIC_OFFLINE_ONLY").put("status", "PROPOSED").put("anchor", "a".repeat(64))
        assertEquals(StepVerifier.Status.VERIFIED, StepVerifier.verify("controlled_improvement", true,
            receipt.toString(), JSONObject()).status)
        receipt.put("readBack", false)
        assertEquals(StepVerifier.Status.UNCONFIRMED, StepVerifier.verify("controlled_improvement", true,
            receipt.toString(), JSONObject()).status)
        receipt.put("readBack", true).put("applied", true)
        assertEquals(StepVerifier.Status.UNCONFIRMED, StepVerifier.verify("controlled_improvement", true,
            receipt.toString(), JSONObject()).status)
    }

    @Test fun aResultForOtherNumbersOrAnotherOperationIsNotThisStepsResult() {
        val asked = JSONObject("""{"operation":"multiply","a":6,"b":7}""")
        fun ok(receipt: String) = StepVerifier.verify("arithmetic", true, receipt, asked).verified
        assertTrue(ok("""{"operation":"multiply","a":6.0,"b":7.0,"result":42.0}"""))
        assertFalse(ok("""{"operation":"add","a":6.0,"b":7.0,"result":13.0}"""))
        assertFalse(ok("""{"operation":"multiply","a":21.0,"b":2.0,"result":42.0}"""))
    }
}

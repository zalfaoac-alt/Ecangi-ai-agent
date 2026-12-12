package org.ecangi.agent.iaaa.photos

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PhotoClassificationPreviewTest {
    @Test fun arbitraryOwnerLabelsProduceOnlyProposalsAndLeaveUnknownsUnassigned() {
        val args = JSONObject("""{"ids":[13,17,19],"categories":["طلعات الشتوية","Affiches à trier"],
            "assignments":[{"id":13,"category":"طلعات الشتوية"},{"id":17,"category":null},{"id":19,"category":null}]}""")
        val result = PhotoClassificationPreview.build(args, setOf(13L,17L,19L,23L))
        assertEquals("PREVIEW_ONLY", result.getString("status"))
        assertFalse(result.getBoolean("changed"))
        val grouped = result.getJSONArray("groups")
        assertEquals("طلعات الشتوية", grouped.getJSONObject(0).getString("category"))
        assertEquals(13L, grouped.getJSONObject(0).getJSONArray("ids").getLong(0))
        assertEquals(0, grouped.getJSONObject(1).getJSONArray("ids").length())
        val unresolved = result.getJSONArray("needs_review")
        assertEquals(listOf(17L,19L), (0 until unresolved.length()).map(unresolved::getLong))
        assertFalse(result.toString().contains("23"))
    }

    @Test fun previewIsPrivateAttendedAndItsLabelsCannotAuthorizeAWrite() {
        val name = PhotoClassificationPreview.NAME
        val gate = org.ecangi.agent.iaaa.governance.ActionGate
        assertEquals(org.ecangi.agent.iaaa.governance.ActionGate.Category.PRIVATE_READ, gate.categoryOf(name))
        assertFalse(gate.decide(org.ecangi.agent.iaaa.governance.ActionGate.Request(name, "review my proposal", "", false, false)).allowed)
        val policy = org.ecangi.agent.iaaa.RunPolicy("راجع الصور وما تنقلها")
        policy.observe(name, org.ecangi.agent.iaaa.ToolExecutionRecord("fixture", name, true,
            """{"status":"PREVIEW_ONLY","changed":false}"""))
        assertEquals(org.ecangi.agent.iaaa.RunPolicy.ASK, policy.gate("photos_move", false))
    }

    @Test fun malformedPreviewReturnsActionableReasonsAndChangesNothing() {
        val args = JSONObject("""{"ids":[1],"categories":["Work"],"assignments":[]}""")
        fun code(input: JSONObject) = PhotoClassificationPreview.execute(input) { setOf(1L) }.also {
            assertFalse(it.getBoolean("changed"))
            assertTrue(it.getJSONObject("error").getString("message").isNotBlank())
        }.getJSONObject("error").getString("code")
        assertEquals("MISSING_ASSIGNMENT", code(args))
        assertEquals("EXTRA_FIELD", code(JSONObject(args.toString()).put("move", true)))
        assertEquals("UNKNOWN_ID", code(JSONObject(args.toString()).put("ids", org.json.JSONArray(listOf(2)))))
        assertEquals("UNKNOWN_CATEGORY", code(JSONObject(args.toString()).put("assignments",
            org.json.JSONArray("""[{"id":1,"category":"Other"}]"""))))
    }

    @Test fun onlySuccessfulFindInThisTurnCanAuthorizePreviewIds() {
        val policy = org.ecangi.agent.iaaa.RunPolicy("preview only")
        val args = JSONObject("""{"ids":[1],"categories":["Work"],"assignments":[{"id":1,"category":null}]}""")
        assertEquals("PHOTO_IDS_NOT_OBSERVED_CALL_PHOTOS_FIND", policy.gate(PhotoClassificationPreview.NAME, false, args))
        policy.observe("photos_find", org.ecangi.agent.iaaa.ToolExecutionRecord("find", "photos_find", false, """{"photos":[{"id":1}]}"""))
        assertNotNull(policy.gate(PhotoClassificationPreview.NAME, false, args))
        policy.observe("photos_find", org.ecangi.agent.iaaa.ToolExecutionRecord("find", "photos_find", true, """{"photos":[{"id":1}]}"""))
        assertNull(policy.gate(PhotoClassificationPreview.NAME, false, args))
    }

    @Test fun extraPhotoInventedCategoryConflictAndUnavailableIdsFailClosed() {
        val cases = listOf(
            """{"ids":[1],"categories":["Work"],"assignments":[{"id":2,"category":"Work"}]}""",
            """{"ids":[1],"categories":["Work"],"assignments":[{"id":1,"category":"Other"}]}""",
            """{"ids":[1],"categories":["Work"],"assignments":[{"id":1,"category":"Work"},{"id":1,"category":null}]}""",
            """{"ids":[3],"categories":["Work"],"assignments":[]}""",
            """{"ids":[1],"categories":["../Work"],"assignments":[]}"""
        )
        cases.forEach { assertThrows(IllegalArgumentException::class.java) {
            PhotoClassificationPreview.build(JSONObject(it), setOf(1L,2L))
        } }
    }
}

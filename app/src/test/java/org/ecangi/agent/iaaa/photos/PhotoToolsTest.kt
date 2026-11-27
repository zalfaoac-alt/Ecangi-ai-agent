package org.ecangi.agent.iaaa.photos

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PhotoToolsTest {
    @Test fun theModelsArgumentsBecomeASafeFilter() {
        val f = PhotoTools.filter(JSONObject("""{"album":"Camera","from":"2026-01-01","to":"2026-01-31","min_mb":2,"screenshots":false}"""))
        assertEquals("Camera", f.album); assertEquals(2L * 1_048_576, f.minBytes); assertEquals(false, f.screenshots)
        assertTrue(f.to!! > f.from!!); assertFalse(f.trashed)
    }

    @Test fun photoIdsAreRequiredAndLimited() {
        assertEquals(listOf(5L, 7L), PhotoTools.ids(JSONObject("""{"ids":[5,7,5]}""")))
        assertTrue(runCatching { PhotoTools.ids(JSONObject("{}")) }.isFailure)
        assertTrue(runCatching { PhotoTools.ids(JSONObject("""{"ids":[1,2,3,4,5]}"""), max = 4) }.isFailure)
    }

    @Test fun everyPhotoToolIsClassifiedAndChangesNeedHisWords() {
        val names = listOf("photos_find", "photos_albums", "photos_duplicates", "photos_move", "photos_copy", "photos_edit",
            "photos_trash", "photos_restore", "photos_describe", "photos_share")
        names.forEach { assertNotNull(it, org.ecangi.agent.iaaa.governance.ActionGate.categoryOf(it)) }
        val owner = { t: String -> org.ecangi.agent.iaaa.phone.PhoneIntents.Owner(t) }
        val asked = { tool: String, t: String -> org.ecangi.agent.iaaa.phone.PhoneIntents.ownerAsked(tool, owner(t)) }
        assertTrue(asked("photos_trash", "احذف الصور المكررة"))
        assertTrue(asked("photos_move", "نظّملي صور العرس بألبوم"))
        assertTrue(asked("photos_describe", "شو مكتوب بهالصورة؟"))
        assertFalse(asked("photos_trash", "لا تحذف شي"))                               // a "no" is never a yes
        assertFalse(asked("photos_share", "كم صورة عندي؟"))
    }
}

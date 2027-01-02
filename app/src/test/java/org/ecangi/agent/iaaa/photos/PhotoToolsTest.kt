package org.ecangi.agent.iaaa.photos

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoToolsTest {
    @Test fun theModelsArgumentsBecomeASafeFilter() {
        val f = PhotoTools.filter(JSONObject("""{"album":"Camera","from":"2026-01-01","to":"2026-01-31","min_mb":2,"screenshots":false}"""))
        assertEquals("Camera", f.album); assertEquals(2L * 1_048_576, f.minBytes); assertEquals(false, f.screenshots)
        assertTrue(f.to!! > f.from!!); assertFalse(f.trashed)
    }

    @Test fun aNewPictureIsMadeFromAndroidTenOn() {
        assertEquals(listOf(true, true, false, false), listOf(26, 28, 29, 35)
            .map { PhotoTools.tooOldForNewPictures(it) })
    }

    @Test fun photoIdsAreRequiredAndLimited() {
        assertEquals(listOf(5L, 7L), PhotoTools.ids(JSONObject("""{"ids":[5,7,5]}""")))
        assertTrue(runCatching { PhotoTools.ids(JSONObject("{}")) }.isFailure)
        assertTrue(runCatching { PhotoTools.ids(JSONObject("""{"ids":[1,2,3,4,5]}"""), max = 4) }.isFailure)
    }

    @Test fun everyPhotoToolIsClassifiedAndChangesNeedHisWords() {
        val names = listOf("photos_find", "photos_albums", "photos_duplicates", "photos_move", "photos_copy",
            "photos_edit",
            "photos_trash", "photos_restore", "photos_describe", "photos_share")
        names.forEach { assertNotNull(it, org.ecangi.agent.iaaa.governance.ActionGate.categoryOf(it)) }
        val owner = { t: String -> org.ecangi.agent.iaaa.phone.PhoneIntents.Owner(t) }
        val asked = { tool: String, t: String -> org.ecangi.agent.iaaa.phone.PhoneIntents.ownerAsked(tool, owner(t)) }
        assertTrue(asked("photos_trash", "احذف الصور المكررة"))
        assertTrue(asked("photos_trash", "بدي اتخلص من الصور المكررة"))                // owner's wording, 2026-11-28
        assertTrue(asked("photos_trash", "ادمج الصور المكررة"))
        assertFalse(asked("photos_trash", "لا تتخلص من الصور"))
        assertTrue(asked("photos_move", "نظّملي صور العرس بألبوم"))
        assertTrue(asked("photos_describe", "شو مكتوب بهالصورة؟"))
        assertFalse(asked("photos_trash", "لا تحذف شي"))                               // a "no" is never a yes
        assertFalse(asked("photos_share", "كم صورة عندي؟"))
    }

    @Test fun ordinaryTalkNeverUnlocksPhotoChangesOrSendingPhotos() {
        val asked = { tool: String, t: String -> org.ecangi.agent.iaaa.phone.PhoneIntents.ownerAsked(tool,
            org.ecangi.agent.iaaa.phone.PhoneIntents.Owner(t)) }
        for (t in listOf("شو في جديد اليوم؟", "read this page and summarize", "what's in the news", "اقرأ الصفحة",
            "describe the weather"))
            assertFalse(t, asked("photos_describe", t))
        assertFalse(asked("photos_share", "send me a summary")); assertFalse(asked("photos_move", "sort these numbers"))
        assertFalse(asked("photos_trash", "remove the comma")); assertFalse(asked("photos_trash", "نظف النص"))
        assertFalse(asked("photos_edit", "how do I convert dollars to lira"));
            assertFalse(asked("photos_restore", "رجعلي الجواب بالعربي"))
        assertTrue(asked("photos_describe", "لاقيلي صور البحر"));
            assertTrue(asked("photos_share", "share these photos with Rita"))
        assertTrue(asked("photos_edit", "rotate this picture")); assertTrue(asked("photos_trash", "em7i hal sowar"))
    }

    @Test fun photoIdsRejectCoercionAndOversizedRawSelections() {
        for (raw in listOf("""{"ids":[1.5]}""", """{"ids":["1"]}""", """{"ids":[0]}""",
            """{"ids":[-1]}""", """{"ids":[true]}""", """{"ids":[1,1,1]}""")) {
            assertTrue(raw, runCatching { PhotoTools.ids(JSONObject(raw), max = 2) }.isFailure)
        }
        assertEquals(listOf(2147483648L, 1L), PhotoTools.ids(JSONObject("""{"ids":[2147483648,1]}""")))
        assertNull(PhotoTools.exactId(1.5))
        assertNull(PhotoTools.exactId("1"))
    }

    @Test fun duplicateCoverageIncludesBothRequestedHashTypes() {
        assertFalse(PhotoTools.scanComplete(3, 3, 2, true))
        assertFalse(PhotoTools.scanComplete(3, 2, 2, false))
        assertTrue(PhotoTools.scanComplete(3, 3, 0, false))
        assertTrue(PhotoTools.scanComplete(3, 3, 3, true))
    }

}

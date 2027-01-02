package org.ecangi.agent.iaaa.documents

import org.ecangi.agent.cleanv2.speaking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PictureCopyTest {
    private fun asked(picture: String) = JSONObject("""{"file":"a.png","picture":$picture}""")

    @Test fun theCopyKeepsTheKindOfThePictureUnlessHeWantsAnother() {         // IMG-13
        assertEquals("png", PictureCopy.plan("PNG", asked("""{"rotate":90}""")).format)
        assertEquals("jpeg", PictureCopy.plan("jpg", asked("""{"rotate":90}""")).format)
        assertEquals("jpeg", PictureCopy.plan("heic", asked("""{"grey":true}""")).format)
        assertEquals("webp", PictureCopy.plan("jpg", asked("""{"format":"webp"}""")).format)
        assertEquals(95, PictureCopy.plan("jpg", asked("""{"flip":true}""")).quality)
    }

    @Test fun nothingIsMadeWithoutAChange() {
        assertThrows(IllegalArgumentException::class.java) { PictureCopy.plan("jpg", JSONObject("""{"file":"a.jpg"}""")) }
        assertThrows(IllegalArgumentException::class.java) { PictureCopy.plan("jpg", asked("{}")) }
        assertThrows(IllegalArgumentException::class.java) { PictureCopy.plan("jpg", asked("""{"cover":[[50,0,10,20]]}""")) }
    }

    @Test fun theApprovalWindowSaysTheChangesInPlainWords() {
        val change = asked("""{"rotate":90,"cover":[[0,0,10,10],[20,20,30,30]],"brightness":30,"max_side":1200}""")
        speaking("ar") {
            assertEquals("إخفاء 2 من أجزاء الصورة بمربّع أسود\nتدوير الصورة 90 درجة\nزيادة الإضاءة\nتصغيرها إلى " +
                "1200 نقطة على الأكثر",
                DocumentPreview.changes(change))
        }
        speaking("en") { assertTrue("Turn the picture 90 degrees" in PictureCopy.words(change)) }
        assertFalse("{" in PictureCopy.words(change))
    }

    @Test fun aSavedPictureIsAProvenFileOfTheChat() {
        val receipt = DocumentProof.receipt(DocumentFiles.Receipt("created/a.png", 10, emptyList(), true, true,
            "a".repeat(64)))
        assertEquals("a.png", DocumentProof.parse(receipt)?.name)
        val other = DocumentProof.receipt(DocumentFiles.Receipt("created/a.exe", 10, emptyList(), true, true,
            "a".repeat(64)))
        assertEquals(null, DocumentProof.parse(other))
    }
}

package org.ecangi.agent.cleanv2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AttachmentKindsTest {
    @Test fun whatEagleReadsIsTakenAndNothingElse() {
        listOf("a.PDF", "a.docx", "a.xlsx", "a.pptx", "a.zip", "a.heic", "a.csv", "a.json", "a.opus")
            .forEach { assertTrue(it, AttachmentKinds.readable(it)) }
        listOf("a.apk", "a.exe", "a.mp4", "a.doc", "a", "a.docm").forEach {
            assertFalse(it, AttachmentKinds.readable(it)) }
        assertTrue(AttachmentKinds.oldOffice("A.XLS"))
    }

    @Test fun aNameWithoutAnEndingGetsItFromTheType() {
        assertEquals("Contract.pdf", AttachmentKinds.named("Contract", "application/pdf"))
        assertEquals("file.jpg", AttachmentKinds.named(null, "image/jpeg"))
        assertEquals("run.go.txt", AttachmentKinds.named("run.go", "text/x-go; charset=utf-8"))
        assertEquals("a.docx", AttachmentKinds.named("a.docx", "application/octet-stream"))
        assertEquals("a.doc", AttachmentKinds.named("a.doc", "text/plain"))
        assertEquals("a.apk", AttachmentKinds.named("a.apk", "application/vnd.android.package-archive"))
        assertNull(AttachmentKinds.named(null, null))
        assertNull(AttachmentKinds.endingFor("text/*"))
    }

    @Test fun invisibleLettersGoAndALongNameKeepsItsEnding() {
        assertEquals("agpj.exe", AttachmentKinds.named("a\u202Egpj.exe", null))
        val long = AttachmentKinds.named("تقرير ".repeat(60) + ".pdf", null)!!
        assertTrue(long.length <= 120 && long.endsWith(".pdf"))
        assertEquals(long, FilePickerHelper.safeFileName(long))
    }
}

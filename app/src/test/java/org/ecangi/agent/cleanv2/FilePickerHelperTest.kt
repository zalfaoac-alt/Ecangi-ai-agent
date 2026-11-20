package org.ecangi.agent.cleanv2

import org.junit.Assert.*
import org.junit.Test

class FilePickerHelperTest {
    @Test fun safeFilenameRejectsTraversalAndKeepsValidNames() {
        assertEquals("report.pdf", FilePickerHelper.safeFileName(" report.pdf "))
        assertEquals("مستند.md", FilePickerHelper.safeFileName("مستند.md"))
        assertNull(FilePickerHelper.safeFileName("../secret.txt"))
        assertNull(FilePickerHelper.safeFileName("/etc/passwd"))
        assertNull(FilePickerHelper.safeFileName("folder\\file.txt"))
        assertNull(FilePickerHelper.safeFileName(""))
    }
}

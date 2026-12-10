package org.ecangi.agent.iaaa

import org.junit.Assert.*
import org.junit.Test

class SavedOutputNameTest {
    @Test fun unicodeLeafNamesKeepArabicAccentsSpacesAndExistingAsciiNames() {
        listOf("ملاحظات الشحنة.txt", "تقرير.pdf", "صَحيفة.txt", "Résumé 2026.pdf", "Report-1.txt")
            .forEach { assertTrue(it, SavedOutputName.isValid(it)) }
    }
    @Test fun leafNamesRejectPathsHiddenControlsInvalidExtensionsAndExcessBytes() {
        listOf("", ".hidden.txt", "../private.txt", "dir/report.pdf", "dir\\report.txt",
            "تقرير\u202E.pdf", "a\u0000.txt", "a\u200D.txt", "bad..name.txt", "a .pdf",
            "report.exe", "report.pdf.txt.exe", "界".repeat(80) + ".txt",
            "a".repeat(81) + ".pdf").forEach { assertFalse(it, SavedOutputName.isValid(it)) }
        assertTrue(SavedOutputName.isValid("a".repeat(80) + ".pdf"))
    }
}

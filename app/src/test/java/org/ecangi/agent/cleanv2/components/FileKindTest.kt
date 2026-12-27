package org.ecangi.agent.cleanv2.components

import org.junit.Assert.assertEquals
import org.junit.Test

class FileKindTest {
    @Test fun everyKindHasItsOwnDrawing() {
        mapOf("a.PDF" to FileKind.PDF, "b.docx" to FileKind.WORD, "c.csv" to FileKind.EXCEL,
            "d.pptx" to FileKind.POWERPOINT,
            "e.jpg" to FileKind.PICTURE, "f.mp3" to FileKind.AUDIO, "g.zip" to FileKind.ARCHIVE,
            "h.py" to FileKind.CODE,
            "i.txt" to FileKind.TEXT, "j.bin" to FileKind.OTHER, "k" to FileKind.OTHER)
            .forEach { (name, kind) -> assertEquals(name, kind, FileKind.of(name)) }
        assertEquals("no two kinds look alike", FileKind.entries.size,
            FileKind.entries.map { it.icon.name }.distinct().size)
    }
}

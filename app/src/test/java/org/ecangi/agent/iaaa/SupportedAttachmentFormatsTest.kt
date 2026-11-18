package org.ecangi.agent.iaaa

import org.junit.Assert.*
import org.junit.Test

class SupportedAttachmentFormatsTest {
    @Test fun wildcardPickerDoesNotClaimUnverifiedParsers() {
        val type = SupportedAttachmentFormats
        assertEquals(type.Kind.IMAGE, type.classify("image/jpeg", "photo.jpg"))
        assertEquals(type.Kind.PDF, type.classify("application/octet-stream", "report.pdf"))
        assertEquals(type.Kind.TEXT, type.classify("application/json", "data.json"))
        assertEquals(type.Kind.TEXT, type.classify("text/csv", "inventory.csv"))
        assertEquals(type.Kind.TEXT, type.classify("image/svg+xml", "shape.svg"))
        assertEquals(type.Kind.BINARY_METADATA_ONLY,
            type.classify("application/vnd.openxmlformats-officedocument.wordprocessingml.document", "contract.docx"))
        assertEquals(type.Kind.BINARY_METADATA_ONLY, type.classify("application/zip", "backup.zip"))
    }
}

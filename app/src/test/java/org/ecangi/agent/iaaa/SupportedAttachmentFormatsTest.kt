package org.ecangi.agent.iaaa

import org.junit.Assert.*
import org.junit.Test

class SupportedAttachmentFormatsTest {
    @Test fun wildcardPickerDoesNotClaimUnverifiedParsers() {
        assertEquals(SupportedAttachmentFormats.Kind.IMAGE, SupportedAttachmentFormats.classify("image/jpeg", "photo.jpg"))
        assertEquals(SupportedAttachmentFormats.Kind.PDF, SupportedAttachmentFormats.classify("application/octet-stream", "report.pdf"))
        assertEquals(SupportedAttachmentFormats.Kind.TEXT, SupportedAttachmentFormats.classify("application/json", "data.json"))
        assertEquals(SupportedAttachmentFormats.Kind.TEXT, SupportedAttachmentFormats.classify("text/csv", "inventory.csv"))
        assertEquals(SupportedAttachmentFormats.Kind.TEXT, SupportedAttachmentFormats.classify("image/svg+xml", "shape.svg"))
        assertEquals(SupportedAttachmentFormats.Kind.BINARY_METADATA_ONLY,
            SupportedAttachmentFormats.classify("application/vnd.openxmlformats-officedocument.wordprocessingml.document", "contract.docx"))
        assertEquals(SupportedAttachmentFormats.Kind.BINARY_METADATA_ONLY, SupportedAttachmentFormats.classify("application/zip", "backup.zip"))
    }
}

package org.ecangi.agent.local

import org.junit.Assert.*
import org.junit.Test

class GgufFileHeaderTest {
    @Test fun acceptsGgufMagic() {
        assertTrue(GgufFileHeader.valid(byteArrayOf(0x47, 0x47, 0x55, 0x46)))
    }

    @Test fun rejectsNonGgufContentAndTruncatedHeaders() {
        assertFalse(GgufFileHeader.valid("ZIP!".toByteArray()))
        assertFalse(GgufFileHeader.valid("GGU".toByteArray()))
        assertFalse(GgufFileHeader.valid("GGUFextra".toByteArray()))
    }
}

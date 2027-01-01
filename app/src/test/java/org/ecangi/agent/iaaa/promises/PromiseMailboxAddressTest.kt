package org.ecangi.agent.iaaa.promises

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PromiseMailboxAddressTest {
    @Test fun quotedDisplayNameIsNotASecondRecipient() {
        val one = PromiseMailboxAddress.parse(""""Reader, Maya" <maya@example.test>""")
        assertEquals("maya@example.test", one?.getString("address"))
        assertEquals("Reader, Maya", one?.getString("name"))
        assertNull(PromiseMailboxAddress.parse("maya@example.test, other@example.test"))
    }
}

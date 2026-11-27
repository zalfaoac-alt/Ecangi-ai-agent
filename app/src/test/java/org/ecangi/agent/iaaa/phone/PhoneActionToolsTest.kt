package org.ecangi.agent.iaaa.phone

import org.junit.Assert.assertEquals
import org.junit.Test

class PhoneActionToolsTest {
    @Test fun whatsappBodySpacesAreEncodedForTheLink() {
        // The tools hand this URL to WhatsApp; '+' would show as a plus sign in the message.
        assertEquals("https://wa.me/?text=a%20b", PhoneIntents.whatsappUrl(null, "a b"))
    }
}

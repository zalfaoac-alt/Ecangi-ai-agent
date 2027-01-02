package org.ecangi.agent.iaaa.composio

import org.junit.Assert.assertEquals
import org.junit.Test

class GmailPeopleTest {
    @Test fun aCommaInsideAQuotedNameSeparatesNobody() {
        val people = GmailPeople.of("\"Doe, John\" <j@example.com>, Mona <m@example.com>, ,") { it }
        assertEquals(2, people.getInt("count"))
        assertEquals("""["Doe, John","Mona"]""", people.getJSONArray("names").toString())
    }

    @Test fun anUnfinishedQuoteDoesNotSwallowThePeopleAfterIt() =
        assertEquals(listOf("\"Doe", " John <j@x.org>", " Mona <m@x.org>"),
            GmailPeople.entries("\"Doe, John <j@x.org>, Mona <m@x.org>"))
}

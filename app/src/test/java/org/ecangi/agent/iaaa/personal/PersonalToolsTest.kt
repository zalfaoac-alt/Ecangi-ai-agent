package org.ecangi.agent.iaaa.personal

import org.junit.Assert.assertEquals
import org.junit.Test

class PersonalToolsTest {
    @Test fun calendarRowsAreCapped() { assertEquals(60, PersonalData.MAX_ROWS) }
}

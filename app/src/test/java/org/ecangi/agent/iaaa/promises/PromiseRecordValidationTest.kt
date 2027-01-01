package org.ecangi.agent.iaaa.promises

import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.LocalDate

class PromiseRecordValidationTest {
    private val row = PromiseRecord("fixture", PromiseKind.OWED_BY_OWNER, "Fixture", "person@example.test",
        "I will send the file.", null, "thread_1", "message_1", "I will send the file.", 1L)

    @Test fun validRowIsAcceptedAndDateOrPartyContradictionsFailClosed() {
        PromiseRecordValidation.validate(row)
        val anchor = LocalDate.parse("2032-01-01")
        assertThrows(IllegalArgumentException::class.java) {
            PromiseRecordValidation.validate(row.copy(evidenceDate = anchor, due = anchor.plusDays(1)))
        }
        assertThrows(IllegalArgumentException::class.java) {
            PromiseRecordValidation.validate(row.copy(counterpartyAddress = "name@-.example"))
        }
    }
}

package org.ignacio.next.network

import org.junit.Assert.*
import org.junit.Test
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

class ApiFailureTest {
    @Test fun httpErrorsAreSpecificAndNoFakeResearchIsReturned() {
        val codes = mapOf(401 to "HTTP_401", 402 to "HTTP_402",
            404 to "HTTP_404", 429 to "HTTP_429", 503 to "HTTP_5XX")
        codes.forEach { (status, expected) ->
            assertEquals(expected, ApiFailure.fromHttp(status).code)
        }
    }
    @Test fun transportFaultsAreNotMisrepresentedAsModelAnswers() {
        assertEquals("DNS", ApiFailure.fromException(UnknownHostException()).code)
        assertEquals("TIMEOUT",
            ApiFailure.fromException(SocketTimeoutException()).code)
        assertEquals("TLS", ApiFailure.fromException(SSLException("failed")).code)
    }
    @Test fun arabicErrorDoesNotContainEnglishResearchTemplate() {
        val text = ApiFailure.localized(ApiFailure.fromHttp(429), "ar")
        assertFalse(text.contains("Partial research only"))
        assertTrue(text.contains("المزود"))
    }
}

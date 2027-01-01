package org.ecangi.agent.iaaa.provider

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CompatibleFailureTest {
    @Test fun classifiesWithoutEchoingServiceBodyOrConfusingRefusalsWithNetwork() {
        val kinds = mapOf(401 to CompatibleHttpError.Kind.AUTHENTICATION, 402 to CompatibleHttpError.Kind.BALANCE,
            404 to CompatibleHttpError.Kind.MODEL_NOT_FOUND, 429 to CompatibleHttpError.Kind.RATE_LIMIT,
            400 to CompatibleHttpError.Kind.REQUEST, 500 to CompatibleHttpError.Kind.SERVER,
            307 to CompatibleHttpError.Kind.REDIRECT)
        kinds.forEach { (status, expected) ->
            val error = compatibleHttpFailure(status, "secret private text") as CompatibleHttpError
            assertEquals(expected,error.kind)
            assertFalse(error.message.orEmpty().contains("secret"))
        }
        assertTrue(compatibleHttpFailure(403,"") is CompatibleRefusal)
        assertTrue(compatibleHttpFailure(451,"") is CompatibleRefusal)
        assertTrue(compatibleHttpFailure(400,"""{"error":{"code":"content_filter"}}""") is CompatibleRefusal)
    }
}

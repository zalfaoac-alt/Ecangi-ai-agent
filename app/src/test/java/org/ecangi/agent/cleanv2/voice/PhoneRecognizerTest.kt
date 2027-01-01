package org.ecangi.agent.cleanv2.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhoneRecognizerTest {
    @Test fun aScoreCountsOnlyWhenTheRecognizerGaveOne() {
        assertEquals(0.3f, PhoneRecognizer.sure(floatArrayOf(0.3f, 0.9f))!!, 0f)
        assertNull(PhoneRecognizer.sure(null))
        assertNull(PhoneRecognizer.sure(floatArrayOf()))
        assertNull(PhoneRecognizer.sure(floatArrayOf(0f)))
        assertNull(PhoneRecognizer.sure(floatArrayOf(-1f)))
    }
}

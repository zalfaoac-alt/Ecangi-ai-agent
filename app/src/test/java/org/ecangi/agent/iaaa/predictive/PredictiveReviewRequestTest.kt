package org.ecangi.agent.iaaa.predictive

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PredictiveReviewRequestTest {
    @Test fun aReviewNotificationOpensOnlyBehindTheAppLock() {
        val request = PredictiveReviewRequest()
        request.launched(null, "android.intent.action.MAIN")
        request.lockChanged(locked = false)
        assertFalse(request.open)
        request.arrived("android.intent.action.SEND")
        assertFalse(request.open)
        request.lockChanged(locked = true)
        request.arrived(PredictiveNotification.REVIEW_ACTION)
        assertTrue(request.requested)
        assertFalse(request.open)
        request.lockChanged(locked = false)
        assertTrue(request.open)
        request.close()
        assertFalse(request.open)
        request.launched(false, PredictiveNotification.REVIEW_ACTION)
        assertFalse("A closed review must not reopen when the phone is turned", request.requested)
        request.launched(null, PredictiveNotification.REVIEW_ACTION)
        assertTrue(request.open)
    }
}

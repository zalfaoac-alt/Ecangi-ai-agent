package org.ecangi.agent.iaaa.photos

import android.app.Activity
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoConsentTest {
    @Test fun onlyAndroidsOkCountsAsHisYes() {
        assertTrue(PhotoConsent.approved(Activity.RESULT_OK))
        assertFalse(PhotoConsent.approved(Activity.RESULT_CANCELED))
    }

    @Test fun expiredOrDifferentRequestCannotLaunchSystemConsent() {
        val fresh = "current"
        assertTrue(PhotoConsent.canDispatch(fresh, fresh, false, false, true))
        assertFalse(PhotoConsent.canDispatch(null, fresh, false, false, true))
        assertFalse(PhotoConsent.canDispatch(fresh, "old", false, false, true))
        assertFalse(PhotoConsent.canDispatch(fresh, fresh, true, false, true))
        assertFalse(PhotoConsent.canDispatch(fresh, fresh, false, true, true))
        assertFalse(PhotoConsent.canDispatch(fresh, fresh, false, false, false))
    }

}

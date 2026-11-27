package org.ecangi.agent.iaaa.photos

import android.app.Activity
import org.junit.Assert.*
import org.junit.Test

class PhotoConsentTest {
    @Test fun onlyAndroidsOkCountsAsHisYes() {
        assertTrue(PhotoConsent.approved(Activity.RESULT_OK))
        assertFalse(PhotoConsent.approved(Activity.RESULT_CANCELED))
    }
}

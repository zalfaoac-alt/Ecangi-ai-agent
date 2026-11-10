package org.ecangi.agent

import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Robolectric startup smoke test. Compose send/copy interactions need Compose UI test harness. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class UITest {
    @Test fun mainActivityIsDeclaredAndLaunchIntentResolves() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val intent = Intent(context, MainActivity::class.java)
        assertEquals(MainActivity::class.java.name, intent.component?.className)
        val info = context.packageManager.getActivityInfo(intent.component!!, 0)
        assertEquals(MainActivity::class.java.name, info.name)
    }
}

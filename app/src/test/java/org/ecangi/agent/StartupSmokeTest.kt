package org.ecangi.agent

import androidx.test.core.app.ActivityScenario
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class StartupSmokeTest {
    @Test fun engineControlsPersistAndStop() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val controls = EngineControls(context)
        val oldStop = controls.stopped
        val oldInternet = controls.internetAllowed
        try {
            controls.stopped = true
            check(EngineControls(context).stopped)
            check(runCatching { controls.checkActive() }.isFailure)
            controls.stopped = false
            controls.internetAllowed = false
            check(runCatching { controls.checkNetwork() }.isFailure)
            controls.internetAllowed = true
            controls.checkNetwork()
        } finally {
            controls.stopped = oldStop
            controls.internetAllowed = oldInternet
        }
    }
    @Test fun lifecycleFactoriesHaveUsableConstructors() {
        // Guard the Android Lifecycle Java-reflection entry points against DI regressions.
        val type = ChatViewModel::class.java
        checkNotNull(type.getConstructor(android.app.Application::class.java))
        checkNotNull(type.getConstructor(android.app.Application::class.java,
            androidx.lifecycle.SavedStateHandle::class.java))
    }
    @Test fun mainActivityLaunches() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                check(!activity.isFinishing)
            }
        }
    }
}

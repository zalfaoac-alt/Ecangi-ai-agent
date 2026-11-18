package org.ecangi.agent

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent

/**
 * Consent-only accessibility service foundation.
 * No window tree capture, clicks, gestures, typing or app automation.
 * Android user must enable it manually in Settings.
 */
class SovereignAccessibilityService : AccessibilityService() {
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Intentionally no-op: external app interaction requires an audited
        // per-action approval protocol and is not enabled in this release.
    }

    override fun onInterrupt() = Unit
}

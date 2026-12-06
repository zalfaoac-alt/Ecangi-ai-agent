package org.ecangi.agent.iaaa.screen

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenTargetFreshnessTest {
    private val screen = ScreenTargetFreshness.Window(8, "org.example.fixture")
    private val target = ScreenElement(1, "Draft", "EditText", 10, 20, 220, 70, true, true, false)
    private val node = ScreenTargetFreshness.Node(screen, target, true, true, false)

    private fun matches(
        active: ScreenTargetFreshness.Window = screen, live: ScreenTargetFreshness.Node = node,
        expected: ScreenElement = target, typing: Boolean = true
    ) = ScreenTargetFreshness.matches(screen, active, expected, live, 300, 500, typing)

    @Test fun aCurrentEditableFieldIsStillUsable() = assertTrue(matches())

    @Test fun typingCannotReuseAnElementFromAnotherWindowOrPackage() {
        assertFalse(matches(active = screen.copy(id = 9)))
        assertFalse(matches(live = node.copy(window = screen.copy(packageName = "org.example.other"))))
        assertFalse(matches(live = node.copy(window = screen.copy(id = null))))
    }

    @Test fun renamedMovedDisabledOrPasswordFieldsAreRefused() {
        assertFalse(matches(live = node.copy(element = target.copy(text = "New field"))))
        assertFalse(matches(live = node.copy(element = target.copy(left = 11))))
        assertFalse(matches(live = node.copy(enabled = false)))
        assertFalse(matches(live = node.copy(visible = false)))
        assertFalse(matches(live = node.copy(password = true)))
    }

    @Test fun nonEditableFieldsCannotReceiveTextButRemainEligibleForSafeTaps() {
        val button = target.copy(editable = false)
        assertFalse(matches(live = node.copy(element = button), expected = button))
        assertTrue(matches(live = node.copy(element = button), expected = button, typing = false))
    }
    @Test fun navigationNeverDispatchesAgainstAChangedProtectedOrStoppedWindow() {
        val allowed = ScreenTargetFreshness.Window(12, "example.notes")
        val protected = ScreenTargetFreshness.Window(12, "example.bank")
        var effects = 0
        fun dispatch(expected: ScreenTargetFreshness.Window, actual: ScreenTargetFreshness.Window?,
            connected: Boolean = true, stopped: Boolean = false) =
            ScreenTargetFreshness.dispatchNavigation(expected, actual, connected, stopped) { effects++; true }

        for (changed in listOf(null, allowed.copy(id = null), allowed.copy(id = 13), protected))
            org.junit.Assert.assertNull(dispatch(allowed, changed))
        org.junit.Assert.assertNull(dispatch(protected, protected))
        org.junit.Assert.assertNull(dispatch(allowed, allowed, stopped = true))
        org.junit.Assert.assertNull(dispatch(allowed, allowed, connected = false))
        org.junit.Assert.assertEquals(0, effects)
        org.junit.Assert.assertEquals(true, dispatch(allowed, allowed))
        org.junit.Assert.assertEquals(1, effects)
    }

}

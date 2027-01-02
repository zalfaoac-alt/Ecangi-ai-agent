package org.ecangi.agent.iaaa.screen

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenTargetFreshnessTest {
    private val screen = ScreenTargetFreshness.Window(8, "org.example.fixture")
    private val target = ScreenElement(1, "Draft", "EditText", 10, 20, 220, 70, true, true, false)
    private val node = ScreenTargetFreshness.Node(screen, target, true, true, false)

    private val permit = ScreenPermit.take(ScreenRun())

    private fun matches(
        active: ScreenTargetFreshness.Window = screen, live: ScreenTargetFreshness.Node = node,
        expected: ScreenElement = target, typing: Boolean = true
    ) = ScreenTargetFreshness.matches(screen, active, expected, live, 300, 500, typing, permit)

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

    @Test fun anIndexCannotAuthorizeTappingNonClickableOrInvalidGeometry() {
        val bad = listOf(target.copy(clickable = false, editable = false), target.copy(left = 80, right = 10),
            target.copy(top = 50, bottom = 50), target.copy(left = -20, right = 40), target.copy(right = 350))
        for (element in bad) assertFalse(element.toString(), matches(live = node.copy(element = element), expected =
            element, typing = false))
        assertTrue(matches(typing = false))
    }
    @Test fun matchingWindowIdentityStillCannotAuthorizeAnUnsafeAppOrSensitiveField() {
        for (badWindow in listOf(screen.copy(id = null), screen.copy(packageName = ""),
            screen.copy(packageName = "com.paypal.android.p2pmobile"))) {
            assertFalse(ScreenTargetFreshness.matches(badWindow, badWindow, target,
                node.copy(window = badWindow), 300, 500, true, permit))
        }
        val sensitive = target.copy(text = "Confirm")
        assertFalse(matches(expected = sensitive, live = node.copy(element = sensitive)))
        permit.approve(sensitive)
        assertTrue("his yes to this very element", matches(expected = sensitive, live = node.copy(element = sensitive)))
        assertFalse("not to one that only looks the same",
            matches(expected = sensitive.copy(), live = node.copy(element = sensitive)))
        for (bad in listOf(target.copy(top = -1), target.copy(bottom = 501))) {
            assertFalse(matches(expected = bad, live = node.copy(element = bad)))
        }
    }

}

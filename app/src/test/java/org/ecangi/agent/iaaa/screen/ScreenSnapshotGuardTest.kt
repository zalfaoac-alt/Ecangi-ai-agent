package org.ecangi.agent.iaaa.screen

import org.ecangi.agent.iaaa.screen.ScreenSnapshotGuard.Result
import org.junit.Assert.assertEquals
import org.junit.Test

class ScreenSnapshotGuardTest {
    private val window = ScreenSnapshotGuard.Window("org.eagle.test.fixture", 1)
    private val item = ScreenSnapshotGuard.Target(ScreenElement(1, "Preview", "Button", 0, 0, 20, 20,
        clickable = true, editable = false, scrollable = false), window.packageName, 1,
        "org.eagle.test.fixture:id/preview", "Preview", null, enabled = true, password = false)
    private var token = 0
    private val guard = ScreenSnapshotGuard { (++token).toString() }
    private var applied = 0
    private fun act(id: String, target: ScreenSnapshotGuard.Target? = item, typing: Boolean = false,
        stopped: () -> Boolean = { false }, windowNow: () -> ScreenSnapshotGuard.Window? = { window },
        platformResult: Boolean = true) = guard.act(id, 1, typing, stopped, windowNow, { target }) {
        applied++; platformResult
    }

    @Test fun sameNodeInSameWindowActsOnce() {
        val id = guard.replace(window, listOf(item))
        assertEquals(Result.APPLIED, act(id))
        assertEquals(Result.STALE, act(id))
        assertEquals(1, applied)
    }

    @Test fun replacementAndInvalidationCannotReuseOldSnapshot() {
        val old = guard.replace(window, listOf(item))
        val next = guard.replace(window, listOf(item))
        assertEquals(Result.STALE, act(old))
        guard.invalidate()
        assertEquals(Result.STALE, act(next))
        assertEquals(0, applied)
    }

    @Test fun everyChangedOrUnavailableNodeIsRejectedWithoutEffects() {
        val changed = listOf(null, item.copy(text = "Current item"),
            item.copy(description = "Another item"),
            item.copy(resourceId = "other"), item.copy(windowId = 2),
            item.copy(enabled = false), item.copy(element = item.element.copy(right = 35)))
        changed.forEach { node ->
            assertEquals(Result.STALE, act(guard.replace(window, listOf(item)), target = node))
        }
        assertEquals(0, applied)
    }

    @Test fun foregroundChangesBeforeOrDuringRefreshNeverDispatch() {
        val different = window.copy(windowId = 2)
        assertEquals(Result.STALE, act(guard.replace(window, listOf(item)), windowNow = { different }))
        var visits = 0
        assertEquals(Result.STALE, act(guard.replace(window, listOf(item)),
            windowNow = { if (visits++ == 0) window else different }))
        assertEquals(0, applied)
    }

    @Test fun stoppedAndProtectedWindowsAreRejected() {
        var checks = 0
        assertEquals(Result.STOPPED, act(guard.replace(window, listOf(item)), stopped = { checks++ > 0 }))
        assertEquals(Result.BLOCKED, act(guard.replace(window, listOf(item)),
            windowNow = { ScreenSnapshotGuard.Window("example.bank", 2) }))
        assertEquals(0, applied)
    }

    @Test fun sensitiveLabelsAndPasswordFieldsAreLeftToTheOwner() {
        val cases = listOf(item.copy(description = "Confirm"), item.copy(password = true))
        cases.forEach { x -> assertEquals(Result.NEEDS_OWNER, act(guard.replace(window, listOf(x)), target = x)) }
        assertEquals(0, applied)
    }

    @Test fun unsupportedPlatformActionDoesNotRetryOrUseCoordinates() {
        val id = guard.replace(window, listOf(item))
        assertEquals(Result.UNSUPPORTED, act(id, platformResult = false))
        assertEquals(Result.STALE, act(id))
        assertEquals(1, applied)
    }

    @Test fun typingRequiresTheSameEditableNode() {
        assertEquals(Result.UNSUPPORTED, act(guard.replace(window, listOf(item)), typing = true))
        val field = item.copy(element = item.element.copy(editable = true))
        assertEquals(Result.APPLIED, act(guard.replace(window, listOf(field)), target = field, typing = true))
        assertEquals(1, applied)
    }
}

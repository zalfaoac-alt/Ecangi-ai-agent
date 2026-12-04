package org.ecangi.agent.iaaa.screen

import java.util.UUID

/** A snapshot grants no permission; it only binds a numbered action to what was observed. */
internal class ScreenSnapshotGuard(private val newId: () -> String = { UUID.randomUUID().toString() }) {
    data class Window(val packageName: String, val windowId: Int)
    data class Target(val element: ScreenElement, val packageName: String, val windowId: Int,
        val resourceId: String?, val text: String?, val description: String?, val enabled: Boolean, val password: Boolean)
    enum class Result { APPLIED, STALE, NEEDS_OWNER, STOPPED, BLOCKED, UNSUPPORTED }
    private data class Read(val id: String, val window: Window, val targets: List<Target>)
    private var read: Read? = null

    fun replace(window: Window, targets: List<Target>): String =
        newId().also { read = Read(it, window, targets.toList()) }

    fun matches(id: String): Boolean = read?.id == id

    fun invalidate() { read = null }

    /** Caller serializes reads, events and action; refresh must resolve the same original node, never a new index. */
    fun act(id: String, index: Int, typing: Boolean, stopped: () -> Boolean,
        activeWindow: () -> Window?, refresh: () -> Target?, apply: () -> Boolean): Result {
        if (stopped()) return Result.STOPPED
        val seen = read ?: return Result.STALE
        if (id != seen.id) return Result.STALE
        invalidate() // a read is single-use, including a rejected action or a platform failure
        val expected = seen.targets.getOrNull(index - 1) ?: return Result.STALE
        val initial = activeWindow() ?: return Result.STALE
        if (ScreenPolicy.isBlockedPackage(initial.packageName)) return Result.BLOCKED
        if (initial != seen.window) return Result.STALE
        val current = refresh() ?: return Result.STALE
        if (current != expected || current.packageName != initial.packageName || current.windowId != initial.windowId)
            return Result.STALE
        if (current.password || listOfNotNull(current.element.text, current.text, current.description,
                current.resourceId?.substringAfterLast('/')).any(ScreenPolicy::isSensitive)) return Result.NEEDS_OWNER
        if (!current.enabled || (if (typing) !current.element.editable else !current.element.clickable))
            return Result.UNSUPPORTED
        if (stopped()) return Result.STOPPED
        if (activeWindow() != initial) return Result.STALE
        return if (apply()) Result.APPLIED else Result.UNSUPPORTED
    }
}

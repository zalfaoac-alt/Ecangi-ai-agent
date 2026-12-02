package org.ecangi.agent.iaaa.execution

import java.util.concurrent.atomic.AtomicBoolean

/**
 * Corrective register R02: is the owner here? True while Eagle is on screen (MainActivity between onResume and onPause),
 * or while his voice session is on. Checked before each step that needs him, never assumed once at the start.
 */
object AppPresence {
    val onScreen = AtomicBoolean(false)
    fun here(voiceOn: Boolean = false): Boolean = onScreen.get() || voiceOn
}

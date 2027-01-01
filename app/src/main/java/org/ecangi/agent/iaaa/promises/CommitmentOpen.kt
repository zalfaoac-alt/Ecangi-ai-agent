package org.ecangi.agent.iaaa.promises

import android.content.Intent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** A tap on a commitment alert opens the commitments themselves, not just Eagle. */
internal object CommitmentOpen {
    const val EXTRA = "eagle_open_commitments"
    private val asked = MutableStateFlow(false)
    val requests: StateFlow<Boolean> = asked

    fun accept(intent: Intent?) { if (intent?.getBooleanExtra(EXTRA, false) == true) request() }
    fun request() { asked.value = true }
    fun taken() { asked.value = false }
}

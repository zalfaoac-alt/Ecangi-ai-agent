package org.ecangi.agent.cleanv2

import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

/**
 * The screen is written from the main thread only. A screen's own scope goes on wherever its background work ended when
 * the screen is driven by Compose's test clock, so that two threads could write one screen at once: lost taps, and
 * crashes inside Compose. Both ways here name the main thread, so it no longer depends on who drives the screen.
 */
@Composable
internal fun rememberMainScope(): CoroutineScope = rememberCoroutineScope { Dispatchers.Main.immediate }

/** Background work started by a screen: [work] runs off the main thread, and what follows it is on the main thread again. */
internal suspend fun <T> offMain(where: CoroutineContext = Dispatchers.IO, work: suspend CoroutineScope.() -> T): T =
    withContext(Dispatchers.Main.immediate) { withContext(where, work) }

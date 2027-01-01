package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.clickable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** ACC-12: an error is read aloud by the phone's screen reader when it appears, without a search for it. */
internal fun Modifier.announced(): Modifier = semantics { liveRegion = LiveRegionMode.Polite }

/** ACC-01: a switch, box or slider stands beside its words; the screen reader needs them on the control itself. */
internal fun Modifier.named(words: String): Modifier = semantics { contentDescription = words }

/** ACC-08: a title the screen reader can jump to. */
internal fun Modifier.asHeading(): Modifier = semantics { heading() }

internal const val TOUCH_SIZE = 48

/** ACC-05: a line of text that opens something: as tall as a finger, and said to be a button that does [does]. */
internal fun Modifier.opensOnTouch(does: String, onClick: () -> Unit): Modifier =
    clickable(onClickLabel = does, role = Role.Button, onClick = onClick).heightIn(min = TOUCH_SIZE.dp).wrapContentHeight()

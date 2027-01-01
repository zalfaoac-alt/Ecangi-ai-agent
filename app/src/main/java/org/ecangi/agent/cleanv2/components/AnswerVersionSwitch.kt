package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import org.ecangi.agent.cleanv2.AnswerVersions
import org.ecangi.agent.cleanv2.tr

internal val LocalVersionSteps = compositionLocalOf<VersionSteps?> { null }

/** "‹ 2/3 ›" under an answer that was given more than once. */
@Composable
internal fun answerVersionSwitch() {
    val steps = LocalVersionSteps.current ?: return
    Row(Modifier.testTag("eagle-answer-versions"), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { steps.go(-1) }, enabled = steps.can(-1), modifier = Modifier.size(48.dp).why(WhyNot.first(!steps.can(-1) to tr("هذه أول نسخة.")))) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, if (steps.edits) tr("النسخة السابقة") else tr("الجواب السابق"), Modifier.size(18.dp))
        }
        Text(steps.shown, maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        IconButton(onClick = { steps.go(1) }, enabled = steps.can(1),
            modifier = Modifier.size(48.dp).why(WhyNot.first(!steps.can(1) to tr("هذه آخر نسخة.")))) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, if (steps.edits) tr("النسخة التالية") else tr("الجواب التالي"), Modifier.size(18.dp))
        }
    }
}

/** The versions of the answer, or of his edited message, being drawn, and what a step to another one does. */
internal class VersionSteps(val place: AnswerVersions.Place, val edits: Boolean = false, val show: (Int) -> Unit) {
    fun can(step: Int): Boolean = place.number + step in 1..place.count
    fun go(step: Int) { if (can(step)) show(place.number + step) }
    val shown: String get() = "${place.number}/${place.count}"
}

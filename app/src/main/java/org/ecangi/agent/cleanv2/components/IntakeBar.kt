package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import org.ecangi.agent.cleanv2.tr

/** One line above the message box while files arrive. */
@Composable
internal fun intakeBar(state: IntakeState) {
    if (state.line.isBlank()) return
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).testTag("eagle-intake"),
        verticalAlignment = Alignment.CenterVertically) {
        Text(state.line, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
        TextButton(onClick = state::stop) { Text(tr("إيقاف")) }
    }
}

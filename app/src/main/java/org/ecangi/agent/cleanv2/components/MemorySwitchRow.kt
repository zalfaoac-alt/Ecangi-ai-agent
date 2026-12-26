package org.ecangi.agent.cleanv2.components

import android.content.Context
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.deepmemory.MemorySwitch

/** What the row says beside the switch. */
internal fun memorySwitchText(on: Boolean): String = if (on) tr("الذاكرة تعمل")
    else tr("الذاكرة متوقفة: لا يحفظ إيجل شيئاً جديداً ولا يستعمل المحفوظ. لم يُحذف شيء.")

@Composable
internal fun memorySwitch(context: Context) {
    var on by remember { mutableStateOf(!MemorySwitch.off(context)) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(memorySwitchText(on), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked = on, onCheckedChange = { MemorySwitch.set(context, off = !it); on = it },
            modifier = Modifier.testTag("eagle-memory-switch").named(memorySwitchText(on)))
    }
}

package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

internal const val EMPTY_STATE_PROMPT = "What can I help with?"

@Composable
fun ChatEmptyState() {
    Box(modifier = Modifier.fillMaxSize().padding(20.dp), contentAlignment = Alignment.Center) {
        Text(text = EMPTY_STATE_PROMPT, style = MaterialTheme.typography.headlineSmall)
    }
}

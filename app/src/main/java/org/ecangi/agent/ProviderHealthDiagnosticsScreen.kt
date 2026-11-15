package org.ecangi.agent

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext

@Composable
fun ProviderHealthDiagnosticsScreen() {
    val context = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    val health = remember(refresh) { SmartRouter(context).providerHealth() }
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text("DeepSeek Diagnostics", style = MaterialTheme.typography.headlineSmall)
        TextButton(onClick = { refresh++ }) { Text("Refresh") }
        LazyColumn {
            health.filterKeys { it == "deepseek" }.forEach { (provider, state) ->
                item {
                    HorizontalDivider()
                    Text(provider, style = MaterialTheme.typography.titleMedium)
                    Text(state.status.name)
                    Text(if (state.reason.isBlank()) "No active failure" else state.reason)
                    if (state.remainingMs > 0) Text("Cooldown remaining: ${(state.remainingMs + 999) / 1000}s")
                    Spacer(Modifier.height(12.dp))
                }
            }
        }
    }
}

package org.ecangi.agent.cleanv2

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.ecangi.agent.IgnacioTheme

/** Separate launcher entry avoids modifying legacy MainActivity or ChatViewModel. */
class CleanChatActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { IgnacioTheme { CleanChatScreen() } }
    }
}

@Composable
fun CleanChatScreen(vm: CleanChatViewModel = viewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val scroll = rememberLazyListState()
    LaunchedEffect(state.lines.size) {
        if (state.lines.isNotEmpty()) scroll.animateScrollToItem(state.lines.lastIndex)
    }
    Scaffold(topBar = { Surface(tonalElevation = 2.dp) {
        Text("Ignacio — Clean V2", Modifier.fillMaxWidth().padding(18.dp),
            style = MaterialTheme.typography.titleLarge)
    } }, bottomBar = {
        Column(Modifier.fillMaxWidth().imePadding().navigationBarsPadding().padding(12.dp)) {
            if (state.error.isNotBlank()) Text(state.error, color = MaterialTheme.colorScheme.error)
            Row {
                OutlinedTextField(value = state.input, onValueChange = vm::input,
                    modifier = Modifier.weight(1f), placeholder = { Text("Message / رسالة") },
                    maxLines = 4)
                Spacer(Modifier.width(8.dp))
                Button(onClick = vm::send, enabled = !state.busy && state.input.isNotBlank()) {
                    Text("Send")
                }
            }
        }
    }) { padding ->
        LazyColumn(state = scroll, modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (state.lines.isEmpty()) item { Text("Ask Ignacio a question.") }
            items(state.lines) { line ->
                Column(Modifier.fillMaxWidth()) {
                    Text(if (line.role == "user") "You" else "Ignacio",
                        style = MaterialTheme.typography.labelMedium)
                    Surface(shape = RoundedCornerShape(14.dp),
                        color = if (line.role == "user") MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surfaceVariant) {
                        Text(line.content, Modifier.fillMaxWidth().padding(12.dp),
                            style = TextStyle(textDirection = TextDirection.Content))
                    }
                }
            }
            if (state.busy) item { CircularProgressIndicator(Modifier.size(24.dp)) }
        }
    }
}

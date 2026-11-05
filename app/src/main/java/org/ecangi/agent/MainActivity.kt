package org.ecangi.agent

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                var message by remember { mutableStateOf("") }
                Scaffold(topBar = { Text("Ignacio AI agent", modifier = Modifier.padding(20.dp)) }) { padding ->
                    Column(Modifier.padding(padding).padding(20.dp)) {
                        Text("Native Android foundation", style = MaterialTheme.typography.titleLarge)
                        Spacer(Modifier.height(12.dp))
                        Text("Groq connection and secure authentication are not implemented yet.")
                        Spacer(Modifier.height(20.dp))
                        OutlinedTextField(value = message, onValueChange = { message = it }, label = { Text("Message") })
                        Button(onClick = {}, enabled = false) { Text("Send (coming next)") }
                    }
                }
            }
        }
    }
}

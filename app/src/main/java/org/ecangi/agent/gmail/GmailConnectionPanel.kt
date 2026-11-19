package org.ecangi.agent.gmail

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.auth.api.identity.RevokeAccessRequest
import com.google.android.gms.common.api.Scope

/** Gmail OAuth2 is always launched by an explicit tap; never by a model/tool call. */
@Composable
fun GmailConnectionPanel(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val scope = remember { Scope("https://www.googleapis.com/auth/gmail.modify") }
    var status by remember { mutableStateOf(
        if (GmailSession.connected()) "Gmail linked for this session."
        else "Not connected. Google OAuth2 consent is required.") }
    var connected by remember { mutableStateOf(GmailSession.connected()) }

    fun accept(result: AuthorizationResult) {
        try {
            check(scope.scopeUri in result.grantedScopes) {
                "Gmail modify scope was not granted"
            }
            val key = result.accessToken.orEmpty()
            GmailSession.connect(key)
            status = "Google consent granted; verifying Gmail account…"
            coroutineScope.launch {
                try {
                    val profile = GmailApi().get("/profile")
                    val address = profile.optString("emailAddress")
                    GmailSession.markVerifiedAccount(address)
                    connected = true
                    status = "Verified Gmail account: " + address +
                        ". Search/read enabled. Label writes require two confirmations."
                } catch (_: Exception) {
                    GmailSession.disconnect()
                    connected = false
                    status = "Google consent received, but Gmail API profile could not be verified. " +
                        "Check Gmail API enablement and Google Cloud OAuth configuration."
                }
            }
        } catch (_: Exception) {
            GmailSession.disconnect()
            connected = false
            status = "Authorization did not grant the required Gmail permission."
        }
    }

    val flow = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()) { reply ->
        if (reply.resultCode == Activity.RESULT_OK && reply.data != null) {
            try {
                val result = Identity.getAuthorizationClient(context)
                    .getAuthorizationResultFromIntent(reply.data!!)
                accept(result)
            } catch (_: Exception) {
                status = "Google authorization failed or was cancelled."
            }
        } else status = "Gmail authorization cancelled."
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Connect Gmail securely") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(status)
                Text("Google OAuth2 only. No password or refresh token stored. " +
                    "Gmail access tokens remain in process memory and expire. " +
                    "Search and read are allowed; modifying labels requires two-step approval.")
                Text("Google Cloud must register package org.ignacio.aiagent and " +
                    "the installed APK signing certificate SHA-1. Restricted Gmail scopes " +
                    "may require Google OAuth app verification.",
                    style = MaterialTheme.typography.bodySmall)
                Button(onClick = {
                    status = "Opening Google authorization…"
                    val request = AuthorizationRequest.builder()
                        .setRequestedScopes(listOf(scope)).build()
                    Identity.getAuthorizationClient(context).authorize(request)
                        .addOnSuccessListener { result ->
                            if (result.hasResolution()) {
                                val intent = result.pendingIntent
                                if (intent == null) status = "Google consent intent unavailable."
                                else flow.launch(IntentSenderRequest.Builder(
                                    intent.intentSender).build())
                            } else accept(result)
                        }
                        .addOnFailureListener { _ ->
                            status = "Authorization unavailable. Check Google Play services " +
                                "and registered Android OAuth application."
                        }
                }) { Text(if (connected) "Refresh authorization" else "Connect Gmail") }
                OutlinedButton(enabled = connected, onClick = {
                    GmailSession.disconnect()
                    connected = false
                    status = "Gmail session disconnected. Requesting Google grant revocation…"
                    val revoke = RevokeAccessRequest.builder()
                        .setScopes(listOf(scope)).build()
                    Identity.getAuthorizationClient(context).revokeAccess(revoke)
                        .addOnSuccessListener {
                            status = "Gmail session disconnected and Google grant revoked."
                        }
                        .addOnFailureListener {
                            status = "Local session cleared. Google grant revocation was " +
                                "not confirmed; revoke Ignacio in your Google account."
                        }
                }) { Text("Disconnect and revoke Gmail access") }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

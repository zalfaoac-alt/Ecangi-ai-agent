package org.ecangi.agent.visionaction

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.util.UUID

/**
 * Opt-in preview workflow. Capture and review are explicit. A screenshot is never
 * persisted; no action is issued without a second, visible approval tap.
 */
class VisionActionActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { VisionActionPanel(this) }
    }
}

@Composable
private fun VisionActionPanel(activity: VisionActionActivity) {
    var target by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("Choose a target, then request Android screen-capture consent.") }
    var screenshot by remember { mutableStateOf<ByteArray?>(null) }
    var location by remember { mutableStateOf<VisualTarget?>(null) }
    var protocol by remember { mutableStateOf<VisionActionProtocol?>(null) }
    var preview by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var verifying by remember { mutableStateOf(false) }
    var expectedDigest by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val captureLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode != Activity.RESULT_OK || result.data == null) {
            status = "Android screen capture denied"
        } else {
            OneShotProjectionService.onCapture = { bytes, error ->
                activity.runOnUiThread {
                    if (bytes == null) {
                        status = error ?: "Screen capture failed"
                    } else {
                        preview?.recycle()
                        preview = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                        screenshot = bytes
                        if (!verifying) {
                            location = null
                            protocol = null
                        }
                        status = if (verifying) "Post-action image captured. Verify visually before confirming."
                                 else "Screenshot ready. Analyze the selected target."
                    }
                }
            }
            val intent = Intent(activity, OneShotProjectionService::class.java)
                .setAction(OneShotProjectionService.ACTION_CAPTURE)
                .putExtra(OneShotProjectionService.EXTRA_CODE, result.resultCode)
                .putExtra(OneShotProjectionService.EXTRA_DATA, result.data)
            androidx.core.content.ContextCompat.startForegroundService(activity, intent)
        }
    }
    fun capture() {
        screenshot = null
        if (!verifying) { location = null; protocol = null }
        val manager = activity.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        captureLauncher.launch(manager.createScreenCaptureIntent())
    }
    DisposableEffect(Unit) {
        onDispose {
            preview?.recycle()
            screenshot = null
            OneShotProjectionService.onCapture = null
        }
    }
    Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Vision Action — Explicit Consent", style = MaterialTheme.typography.titleLarge)
        Text("Every capture requires Android consent. Every tap requires separate approval. Do not use for payments, messages, deletion, credentials, or permissions.")
        OutlinedTextField(value = target, onValueChange = { target = it.take(120) },
            label = { Text("Visible control to locate") }, modifier = Modifier.fillMaxWidth())
        Button(onClick = { verifying = false; capture() }, enabled = target.isNotBlank()) { Text("Capture screen with consent") }
        preview?.let { bmp ->
            Image(bitmap = bmp.asImageBitmap(), contentDescription = "Captured screenshot for approval",
                modifier = Modifier.fillMaxWidth())
        }
        Text(status)
        Button(onClick = {
            val bytes = screenshot ?: return@Button
            val bmp = preview ?: return@Button
            scope.launch {
                status = "Analyzing screenshot with Gemini Vision…"
                try {
                    val found = GeminiCoordinateAnalyzer(activity).locate(bytes, target, bmp.width, bmp.height)
                    val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
                        .joinToString("") { "%02x".format(it) }
                    val p = VisionActionProtocol(UUID.randomUUID().toString())
                    p.captured(VisionEvidence(digest, found.explanation.ifBlank { found.label.ifBlank { "Visual target" } }))
                    p.analyzed()
                    p.propose(TargetAction(activity.packageName, found.label.ifBlank { target },
                        "Tap visible control at image (${found.x}, ${found.y})"))
                    protocol = p
                    location = found
                    expectedDigest = digest
                    status = "Model suggestion: ${found.label} at (${found.x}, ${found.y}). Verify screenshot manually. This experimental panel cannot target other app packages."
                } catch (e: Exception) { status = "Vision failed: ${e.javaClass.simpleName}"; location = null }
                finally { screenshot = null }
            }
        }, enabled = screenshot != null && target.isNotBlank()) { Text("Analyze target") }
        location?.let { found ->
            Text("Proposed tap: ${found.label} — x=${found.x}, y=${found.y}")
            Text(found.explanation)

            val p = protocol
            if (p != null && p.stage == VisionStage.PROPOSED) {
                Text("Approval is valid for one tap only. Only non-sensitive controls within Ignacio are supported.")
                Button(onClick = {
                    val metrics = activity.resources.displayMetrics
                    val bmp = preview
                    if (bmp == null || kotlin.math.abs(bmp.width.toDouble() / bmp.height - metrics.widthPixels.toDouble() / metrics.heightPixels) > 0.015) {
                        status = "Blocked: screenshot aspect ratio differs from current display."
                    } else if (!ApprovedTapAccessibilityService.available()) {
                        status = "Enable Ignacio approved single-tap in Android Accessibility settings, then capture again."
                    } else {
                        p.decide(p.approvalForCurrentProposal(true))
                        status = "Dispatching one explicitly approved tap…"
                        val x = (found.x.toDouble() * metrics.widthPixels / bmp.width).toInt()
                        val y = (found.y.toDouble() * metrics.heightPixels / bmp.height).toInt()
                        ApprovedTapAccessibilityService.tapOnce(x, y, metrics.widthPixels, metrics.heightPixels, p) { success ->
                            activity.runOnUiThread {
                                status = if (success) "Tap completed. Capture fresh evidence to verify."
                                    else "Tap failed or cancelled; a new approval is required."
                            }
                        }
                    }
                }) { Text("Approve and tap once") }
                TextButton(onClick = {
                    p.decide(p.approvalForCurrentProposal(false))
                    status = "Action denied"
                }) { Text("Deny action") }
            }
            if (p?.stage == VisionStage.EXECUTED) {
                Button(onClick = { verifying = true; capture() }) { Text("Capture fresh verification screenshot") }
            }
            if (verifying && screenshot != null && p?.stage == VisionStage.EXECUTED) {
                Text("Review the new screenshot. Confirm only if the expected outcome is visibly present.")
                Button(onClick = {
                    val bytes = screenshot ?: return@Button
                    val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
                        .joinToString("") { "%02x".format(it) }
                    runCatching {
                        p.verified(VisionEvidence(digest, "User confirmed visible outcome"), digest != expectedDigest)
                        status = if (p.stage == VisionStage.VERIFIED) "Verified by user against fresh screenshot"
                            else "Verification failed"
                    }.onFailure { status = "Verification rejected: ${it.javaClass.simpleName}" }
                    screenshot = null
                }) { Text("Confirm observed result") }
                TextButton(onClick = {
                    val bytes = screenshot ?: return@TextButton
                    val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
                        .joinToString("") { "%02x".format(it) }
                    runCatching { p.verified(VisionEvidence(digest, "User rejected visible outcome"), false) }
                    status = "Verification failed"
                    screenshot = null
                }) { Text("Result not achieved") }
            }
        }
        Button(onClick = { activity.finish() }) { Text("Cancel and return") }
    }
}

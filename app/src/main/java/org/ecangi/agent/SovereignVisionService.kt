package org.ecangi.agent

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.CompletableDeferred
import org.json.JSONArray
import org.json.JSONObject

/** User-enabled Android accessibility bridge. No automatic external actions. */
class SovereignVisionService : AccessibilityService() {
    companion object {
        @Volatile var instance: SovereignVisionService? = null
            private set
    }
    override fun onServiceConnected() { super.onServiceConnected(); instance = this }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}
    override fun onDestroy() { if (instance === this) instance = null; super.onDestroy() }

    fun snapshot(maxNodes: Int = 250): String {
        val root = rootInActiveWindow ?: return "[]"
        val output = JSONArray()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty() && output.length() < maxNodes) {
            val node = queue.removeFirst()
            val bounds = android.graphics.Rect()
            node.getBoundsInScreen(bounds)
            output.put(JSONObject().put("class", node.className?.toString().orEmpty())
                .put("text", if (node.isPassword) "" else node.text?.toString().orEmpty().take(250))
                .put("description", node.contentDescription?.toString().orEmpty().take(250))
                .put("clickable", node.isClickable).put("editable", node.isEditable)
                .put("bounds", bounds.flattenToString()))
            for (i in 0 until node.childCount) node.getChild(i)?.let(queue::add)
        }
        return output.toString()
    }

    suspend fun tap(x: Int, y: Int): Boolean {
        val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 80)).build()
        val result = CompletableDeferred<Boolean>()
        val dispatched = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) { result.complete(true) }
            override fun onCancelled(gestureDescription: GestureDescription?) { result.complete(false) }
        }, null)
        return dispatched && result.await()
    }
    fun back(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)
}

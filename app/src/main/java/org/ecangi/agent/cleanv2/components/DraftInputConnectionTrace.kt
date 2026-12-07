package org.ecangi.agent.cleanv2.components

import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.view.inputmethod.InputConnectionWrapper
import android.view.inputmethod.TextAttribute
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.PlatformTextInputInterceptor
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import java.util.concurrent.atomic.AtomicInteger

private val connectionIds = AtomicInteger()

// Diagnostic branch only. Observe calls without altering commands, values, return status or lifetime.
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun TraceDraftInputConnection(content: @Composable () -> Unit) {
    val observer = remember {
        PlatformTextInputInterceptor { request, next ->
            val session = connectionIds.incrementAndGet()
            Log.i("EagleDraftProbe", "ime session=$session start t=${SystemClock.uptimeMillis()}")
            try {
                next.startInputMethod(PlatformTextInputMethodRequest { info ->
                    val id = connectionIds.incrementAndGet()
                    object : InputConnectionWrapper(request.createInputConnection(info), false) {
                        init { trace("created") }
                        private fun trace(op: String) {
                            Log.i("EagleDraftProbe", "ime session=$session connection=$id $op t=${SystemClock.uptimeMillis()}")
                        }
                        override fun beginBatchEdit(): Boolean { trace("batch begin"); return super.beginBatchEdit() }
                        override fun endBatchEdit(): Boolean { trace("batch end"); return super.endBatchEdit() }
                        override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
                            trace("commit len=${text?.length}"); return super.commitText(text, newCursorPosition)
                        }
                        override fun commitText(text: CharSequence, newCursorPosition: Int, textAttribute: TextAttribute?): Boolean {
                            trace("commit33 len=${text.length}"); return super.commitText(text, newCursorPosition, textAttribute)
                        }
                        override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean {
                            trace("compose len=${text?.length}"); return super.setComposingText(text, newCursorPosition)
                        }
                        override fun setComposingText(text: CharSequence, newCursorPosition: Int, textAttribute: TextAttribute?): Boolean {
                            trace("compose33 len=${text.length}"); return super.setComposingText(text, newCursorPosition, textAttribute)
                        }
                        override fun finishComposingText(): Boolean {
                            trace("finish composing"); return super.finishComposingText()
                        }
                        override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                            trace("delete before=$beforeLength after=$afterLength"); return super.deleteSurroundingText(beforeLength, afterLength)
                        }
                        override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int): Boolean {
                            trace("delete code points before=$beforeLength after=$afterLength")
                            return super.deleteSurroundingTextInCodePoints(beforeLength, afterLength)
                        }
                        override fun sendKeyEvent(event: KeyEvent): Boolean {
                            trace("key event deletion=${event.keyCode == KeyEvent.KEYCODE_DEL || event.keyCode == KeyEvent.KEYCODE_FORWARD_DEL} action=${event.action}")
                            return super.sendKeyEvent(event)
                        }
                        override fun closeConnection() { trace("closed"); super.closeConnection() }
                    }
                })
            } finally {
                Log.i("EagleDraftProbe", "ime session=$session end t=${SystemClock.uptimeMillis()}")
            }
        }
    }
    InterceptPlatformTextInput(observer, content)
}

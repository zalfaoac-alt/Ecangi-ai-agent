package org.ecangi.agent.fixtures

import android.app.Activity
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout

/** Inert, debug-only UI used to verify Android's own AccessibilityNodeInfo dispatch. */
class ScreenFixtureActivity : Activity() {
    lateinit var button: Button
    lateinit var input: EditText
    var presses = 0
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        button = Button(this).apply {
            isAllCaps = false
            text = "Fixture preview"
            setOnClickListener { presses++ }
        }
        input = EditText(this).apply { setText("Fixture input") }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isFocusableInTouchMode = true
            addView(button)
            addView(input)
            requestFocus()
        })
    }
}

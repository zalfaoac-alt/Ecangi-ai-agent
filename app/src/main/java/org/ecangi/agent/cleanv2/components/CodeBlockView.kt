package org.ecangi.agent.cleanv2.components

import android.widget.Toast
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import org.ecangi.agent.cleanv2.AppLanguage
import org.ecangi.agent.iaaa.cite.CodeHighlight

/** Labels of the code block's own copy button, in the owner's language. */
internal object CodeBlockView {
    fun copy(lang: String): String = when (lang) { "ar" -> "نسخ الكود"; "fr" -> "Copier le code"; else -> "Copy code" }
    fun copied(lang: String): String =
        when (lang) { "ar" -> "تم نسخ الكود"; "fr" -> "Code copié"; else -> "Code copied" }

    /** The colour a highlighted token gets, from the app palette. */
    fun colorOf(kind: CodeHighlight.Kind): Color = when (kind) {
        CodeHighlight.Kind.COMMENT -> EaglePalette.Subtle
        CodeHighlight.Kind.STRING -> EaglePalette.Green
        CodeHighlight.Kind.NUMBER -> EaglePalette.Amber
        CodeHighlight.Kind.KEYWORD -> EaglePalette.Cyan
    }
}

/** A fenced code block: language name, copy button for this block only, simple syntax colours, side scrolling. */
@Composable
internal fun codeBlockView(code: String, language: String) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val lang = remember { AppLanguage.current(context) }
    val styled = remember(code, EaglePalette.dark) {
        buildAnnotatedString {
            append(code)
            CodeHighlight.spans(code).forEach {
                addStyle(SpanStyle(color = CodeBlockView.colorOf(it.kind)), it.start, it.end)
            }
        }
    }
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(6.dp)) {
        Column {
            Row(Modifier.fillMaxWidth().padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(language, style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f))
                IconButton(modifier = Modifier.size(32.dp), onClick = {
                    clipboard.setText(AnnotatedString(code))
                    Toast.makeText(context, CodeBlockView.copied(lang), Toast.LENGTH_SHORT).show()
                }) { Icon(Icons.Default.ContentCopy, CodeBlockView.copy(lang), Modifier.size(16.dp)) }
            }
            Text(
                styled, Modifier.horizontalScroll(rememberScrollState()).padding(8.dp),
                style = MaterialTheme.typography.bodySmall
                    .copy(fontFamily = FontFamily.Monospace, textDirection = TextDirection.Ltr)
            )
        }
    }
}

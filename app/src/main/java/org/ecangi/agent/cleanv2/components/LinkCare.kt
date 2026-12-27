package org.ecangi.agent.cleanv2.components

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import org.ecangi.agent.cleanv2.tr
import java.net.URI

/** SEC-18: a link in an answer opens at once only when its address is plain; otherwise he sees it and decides. */
internal object LinkCare {
    enum class Doubt { NOT_ENCRYPTED, HIDDEN_NAME, LOOKALIKE_LETTERS, NUMBER_ADDRESS, APP_FILE, UNREADABLE }

    private val NUMBERS = Regex("[0-9.]+|\\[.*]")
    private val HOST_IN_LABEL = Regex("(?:https?://)?((?:[\\w-]+\\.)+[a-z]{2,})(?:[/?#:].*)?", RegexOption.IGNORE_CASE)

    fun host(url: String): String? = runCatching { URI(url).host }.getOrNull()?.lowercase()?.removePrefix("www.")

    fun doubt(url: String): Doubt? {
        val uri = runCatching { URI(url) }.getOrNull()
        val host = uri?.host
        return when {
            url.startsWith("mailto:") || url.startsWith("tel:") -> null   // the mail or phone screen shows it
            host == null -> if (url.any { it.code > ASCII }) Doubt.LOOKALIKE_LETTERS else Doubt.UNREADABLE
            uri.userInfo != null -> Doubt.HIDDEN_NAME
            host.split('.').any { it.startsWith("xn--", ignoreCase = true) } -> Doubt.LOOKALIKE_LETTERS
            NUMBERS.matches(host) -> Doubt.NUMBER_ADDRESS
            uri.path.orEmpty().endsWith(".apk", ignoreCase = true) -> Doubt.APP_FILE
            uri.scheme?.lowercase() != "https" -> Doubt.NOT_ENCRYPTED
            else -> null
        }
    }

    /** When the words of a link name one site and the link leads to another, the real site is written beside them. */
    fun label(label: String, url: String): String {
        val named = HOST_IN_LABEL.matchEntire(label.trim())?.groupValues?.get(1)?.lowercase()?.removePrefix("www.")
        val real = host(url)
        return if (named == null || real == null || named == real) label else "$label ($real)"
    }

    fun words(doubt: Doubt): String = when (doubt) {
        Doubt.NOT_ENCRYPTED -> tr("الاتصال بهذا الموقع غير مشفّر، فلا تكتب فيه كلمة سر أو رقماً خاصاً.")
        Doubt.HIDDEN_NAME -> tr("يحمل العنوان اسماً قبل اسم الموقع الحقيقي، وهذه حيلة معروفة.")
        Doubt.LOOKALIKE_LETTERS -> tr("في العنوان أحرف قد تشبه أحرف موقع معروف.")
        Doubt.NUMBER_ADDRESS -> tr("العنوان أرقام بلا اسم موقع.")
        Doubt.APP_FILE -> tr("ينزّل هذا الرابط تطبيقاً على هاتفك.")
        Doubt.UNREADABLE -> tr("تعذّر التعرّف إلى الموقع الذي يقود إليه هذا العنوان.")
    }

    private const val ASCII = 127
}

/** Every link inside [content] passes through [LinkCare] first. */
@Composable
internal fun carefulLinks(content: @Composable () -> Unit) {
    val open = LocalUriHandler.current
    var asked by remember { mutableStateOf<Pair<String, LinkCare.Doubt>?>(null) }
    val careful = remember(open) {
        object : UriHandler {
            override fun openUri(uri: String) {
                val doubt = LinkCare.doubt(uri)
                if (doubt == null) runCatching { open.openUri(uri) } else asked = uri to doubt
            }
        }
    }
    CompositionLocalProvider(LocalUriHandler provides careful, content = content)
    asked?.let { (url, doubt) ->
        AlertDialog(onDismissRequest = { asked = null },
            title = { Text(tr("هل تفتح هذا الرابط؟")) },
            text = { Text(LinkCare.words(doubt) + "\n\n" + url) },
            confirmButton = { TextButton(onClick = { asked = null; runCatching { open.openUri(url) } }) { Text(tr("افتحه")) } },
            dismissButton = { TextButton(onClick = { asked = null }) { Text(tr("لا تفتحه")) } })
    }
}

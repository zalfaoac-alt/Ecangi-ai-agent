package org.ecangi.agent.cleanv2.components

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.ecangi.agent.cleanv2.offMain
import org.ecangi.agent.cleanv2.rememberMainScope
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.composio.AppDirectory
import org.ecangi.agent.iaaa.composio.ComposioAccounts
import org.ecangi.agent.iaaa.composio.ComposioFailure
import org.ecangi.agent.iaaa.composio.ComposioKey
import org.ecangi.agent.iaaa.governance.StrictLocal

/** What the directory says instead of a list, and about one app. */
internal object AppDirectoryWords {
    fun cut(found: AppDirectory.Found): String = if (found.total <= found.apps.size) "" else
        tr("يظهر %s من %s. اطلب المزيد، أو اكتب اسماً لتضييق القائمة.", found.apps.size, found.total)

    fun none(strict: Boolean, key: Boolean): String = when {
        strict -> tr("الوضع المحلي الصارم مشغّل، فلا يسأل Eagle أي خدمة خارجية.")
        !key -> tr("أضف مفتاح Composio من «مفاتيح الخدمات» أولاً، ثم اختر التطبيقات هنا.")
        else -> tr("لا تطبيق بهذا الاسم. جرّب اسمه بالإنكليزية.")
    }

    /** The state of his link to this app, or what connecting it asks of him. */
    fun state(app: AppDirectory.App, live: List<ComposioAccounts.Row>?): String {
        val mine = live.orEmpty().filter { it.toolkit == app.slug }
        return when {
            app.noSignIn -> tr("يعمل بلا تسجيل دخول.")
            mine.any { it.state == "connected" } -> tr("موصول.")
            mine.isNotEmpty() -> mine.firstNotNullOfOrNull { AccountLinkWords.state(it.state) } ?: tr("حالة الربط غير معروفة الآن.")
            app.ready -> tr("غير موصول. يُوصل بضغطة ثم تسجيل دخولك في صفحة التطبيق.")
            else -> tr("يطلب هذا التطبيق مفتاحاً خاصاً بك من موقعه قبل وصله.")
        }
    }

    fun connected(app: AppDirectory.App, live: List<ComposioAccounts.Row>?): Boolean =
        app.noSignIn || live.orEmpty().any { it.toolkit == app.slug && it.state == "connected" }
}

/**
 * The directory of apps: search, what each one is, its own page, its state, and connecting it by his own press. The
 * sign-in happens on the app's page in his browser; Eagle never sees the password.
 */
@Composable
internal fun appDirectory(live: List<ComposioAccounts.Row>?, onClose: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberMainScope()
    var search by remember { mutableStateOf("") }
    var found by remember { mutableStateOf<AppDirectory.Found?>(null) }
    var said by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(search) {
        delay(TYPING_MS)
        said = tr("أبحث…"); val (list, words) = ask(context, search)
        found = list; said = words
    }
    AlertDialog(onDismissRequest = onClose, confirmButton = { TextButton(onClick = onClose) { Text(tr("إغلاق")) } },
        title = { Text(tr("دليل التطبيقات")) },
        text = {
            Column(Modifier.testTag("app-directory")) {
                OutlinedTextField(search, { search = it }, label = { Text(tr("ابحث عن تطبيق")) }, singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("app-directory-search"))
                Text(tr("الوصل يجري عبر حسابك في Composio. وقد يطلب التطبيق نفسه اشتراكاً؛ سعره في صفحته الرسمية."),
                    Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall)
                if (said.isNotEmpty()) Text(said, Modifier.announced().testTag("app-directory-said"))
                LazyColumn {
                    items(found?.apps.orEmpty(), key = { it.slug }) { app ->
                        appRow(context, app, live, busy) {
                            busy = true
                            scope.launch { try { said = renew(context, app.slug) } finally { busy = false } }
                        }
                    }
                    found?.takeIf { it.next != null }?.let { shown -> item {
                        TextButton(enabled = !busy, modifier = Modifier.why(WhyNot.working(busy)).testTag("app-directory-more"), onClick = {
                            busy = true
                            scope.launch { try {
                                val (list, words) = ask(context, search, shown)
                                if (found === shown) { if (list != null) found = list; said = words }
                            } finally { busy = false } }
                        }) { Text(tr("أظهر المزيد")) }
                    } }
                }
            }
        })
}

private const val TYPING_MS = 500L

@Composable
private fun appRow(context: Context, app: AppDirectory.App, live: List<ComposioAccounts.Row>?, busy: Boolean, connect: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Text(app.name, style = MaterialTheme.typography.titleSmall)
        if (app.about.isNotEmpty()) Text(app.about, style = MaterialTheme.typography.bodySmall)
        Text(AppDirectoryWords.state(app, live), style = MaterialTheme.typography.bodySmall)
        Row {
            if (!AppDirectoryWords.connected(app, live) && app.ready) TextButton(enabled = !busy, onClick = connect,
                modifier = Modifier.why(WhyNot.working(busy)).testTag("app-connect-${app.slug}")) { Text(tr("صِل")) }
            app.page?.let { page -> TextButton(onClick = {
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(page)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }) { Text(tr("الصفحة الرسمية")) } }
        }
        HorizontalDivider()
    }
}

/** The list and the words beside it; a failure is said as one, never as "no such app". */
private suspend fun ask(context: Context, search: String, before: AppDirectory.Found? = null): Pair<AppDirectory.Found?, String> = offMain {
    if (StrictLocal.on()) return@offMain null to AppDirectoryWords.none(strict = true, key = true)
    try {
        val found = ComposioKey(context).directory(search, before?.next)?.let { before?.with(it) ?: it }
        found to when {
            found == null -> AppDirectoryWords.none(strict = false, key = false)
            found.apps.isEmpty() -> AppDirectoryWords.none(strict = false, key = true)
            else -> AppDirectoryWords.cut(found)
        }
    } catch (_: ComposioFailure) {
        null to tr("تعذّر فتح الدليل الآن. تحقق من الإنترنت ومن مفتاح Composio.")
    }
}

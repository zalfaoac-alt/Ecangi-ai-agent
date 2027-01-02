package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.rememberMainScope
import org.ecangi.agent.cleanv2.offMain
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.launch
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.composio.AccountList
import org.ecangi.agent.iaaa.composio.ComposioAccounts
import org.ecangi.agent.iaaa.composio.ComposioFailure
import org.ecangi.agent.iaaa.composio.ComposioKey
import org.ecangi.agent.iaaa.composio.ComposioLinkState

/** Under one account: the state of its link, renewing it when it ended, and ending it after a second press. */
@Composable
internal fun accountLink(entry: AccountList.Entry, onChanged: (String) -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberMainScope()
    var asking by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    fun work(job: suspend () -> String) {
        busy = true
        scope.launch { try { onChanged(job()) } finally { busy = false } }
    }
    AccountLinkWords.state(entry.state)?.let {
        Text(it, Modifier.announced(), color = MaterialTheme.colorScheme.error, style =
            MaterialTheme.typography.bodySmall)
    }
    Row {
        if (entry.ended) TextButton(enabled = !busy, onClick = { work { renew(context, entry.rule.toolkit) } },
            modifier = Modifier.why(WhyNot.working(busy)).testTag("account-renew-${entry.id}")) {
                Text(tr("جدّد الربط")) }
        TextButton(enabled = !busy, onClick = { asking = true },
            modifier = Modifier.why(WhyNot.working(busy)).testTag("account-end-${entry.id}")) {
            Text(if (entry.state == AccountList.GONE) tr("إزالة من القائمة") else tr("افصل الحساب"))
        }
    }
    if (asking) AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text(tr("فصل %s؟", entry.rule.shownName.ifBlank { entry.rule.toolkit })) },
        text = { Text(tr("لن يستطيع Eagle قراءة هذا الحساب ولا التصرف فيه بعد ذلك. لا يُحذف شيء من الحساب نفسه، وتستطيع ربطه من جديد لاحقاً. حدوده هنا (عمل أو مستثنى) تُمحى معه.")) },
        confirmButton = { TextButton(modifier = Modifier.testTag("account-end-yes"), onClick = {
            asking = false
            work { finish(context, entry) }
        }) { Text(tr("افصل")) } },
        dismissButton = { TextButton(onClick = { asking = false }) { Text(tr("إلغاء")) } })
}

/** The words about one link: what state it is in, and how ending it went. */
internal object AccountLinkWords {
    /** null = working, or not known: then nothing is said. */
    fun state(state: String?): String? = when (state) {
        ComposioLinkState.EXPIRED -> tr("انتهت صلاحية الربط. لا يستطيع Eagle استعماله حتى تجدده.")
        ComposioLinkState.REVOKED -> tr("سُحب الإذن من التطبيق. لا يستطيع Eagle استعماله.")
        AccountList.GONE -> tr("لم يعد مرتبطاً.")
        "pending" -> tr("الربط لم يكتمل بعد.")
        "not_connected" -> tr("غير متصل الآن.")
        else -> null
    }

    fun ended(direct: Boolean, end: ComposioAccounts.End): String = when (end) {
        ComposioAccounts.End.GONE -> tr("فُصل الحساب، وسحب التطبيق الإذن.")
        ComposioAccounts.End.GONE_APP_NOT_CONFIRMED ->
            if (direct) tr("حُذفت بيانات الدخول من الهاتف. لإبطال كلمة مرور التطبيق نفسها، احذفها من حساب Google.")
            else tr("فُصل الحساب عن Eagle. لم يؤكد التطبيق سحب الإذن عنده؛ راجع التطبيقات المسموح لها في إعدادات حسابك.")
        ComposioAccounts.End.UNKNOWN -> tr("لم أستطع التأكد من فصل الحساب. تحقق من الإنترنت وافتح هذه الشاشة من جديد.")
        ComposioAccounts.End.STILL_LINKED -> tr("لم يُفصل الحساب، وما زال مرتبطاً. حاول من جديد.")
    }
}

private suspend fun finish(context: Context, entry: AccountList.Entry): String = offMain {
    try {
        AccountLinkWords.ended(entry.direct, ComposioKey(context).disconnect(entry.id, entry.state == AccountList.GONE))
    } catch (_: ComposioFailure) {
        AccountLinkWords.ended(entry.direct, ComposioAccounts.End.STILL_LINKED)
    }
}

/** Opens the app's own sign-in page in the browser; the words say what he does next. */
internal suspend fun renew(context: Context, toolkit: String): String {
    val url = offMain {
        try { ComposioKey(context).client().link(toolkit) } catch (_: ComposioFailure) { null }
    } ?: return tr("تعذّر تجهيز رابط التجديد الآن. حاول من جديد.")
    val opened = runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.isSuccess
    return if (opened) tr("أكمل التجديد في المتصفح، ثم افتح هذه الشاشة من جديد.") else tr("تعذّر فتح المتصفح.")
}

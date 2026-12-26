package org.ecangi.agent.cleanv2.components

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.governance.UpdateCheck

/** SEC-22: he picks the update file he received, and Eagle says before he installs it whether it is Eagle's own. */
@Composable
internal fun UpdateCheckRow() {
    val app = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var answer by remember { mutableStateOf<UpdateCheck.Verdict?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            busy = true; answer = null
            answer = withContext(Dispatchers.IO) {
                try { UpdateCheck.file(app, uri) }
                catch (_: java.io.IOException) { UpdateCheck.Verdict.UNREADABLE }
                catch (_: SecurityException) { UpdateCheck.Verdict.UNREADABLE }
            }
            busy = false
        }
    }
    Column {
        TextButton(enabled = !busy, modifier = Modifier.why(WhyNot.working(busy)).testTag("update-check"),
            onClick = { pick.launch(arrayOf("application/vnd.android.package-archive", "application/octet-stream")) }) {
            Text(tr("تحقّق من ملف تحديث قبل تثبيته"))
        }
        answer?.let {
            Text(updateWords(it), Modifier.announced().testTag("update-verdict"), style = MaterialTheme.typography.bodySmall,
                color = if (it in SAFE) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error)
        }
    }
}

private val SAFE = setOf(UpdateCheck.Verdict.NEWER, UpdateCheck.Verdict.SAME)

internal fun updateWords(verdict: UpdateCheck.Verdict): String = when (verdict) {
    UpdateCheck.Verdict.NEWER -> tr("هذا تحديث صحيح لإيجل: التوقيع نفسه، وهو أحدث من النسخة المثبّتة.")
    UpdateCheck.Verdict.SAME -> tr("هذه هي النسخة المثبّتة نفسها.")
    UpdateCheck.Verdict.OLDER -> tr("هذا الملف من إيجل، لكنه أقدم من النسخة المثبّتة. لا تثبّته إلا إذا أردت الرجوع إليها.")
    UpdateCheck.Verdict.UNKNOWN_LINE -> tr("توقيع هذا الملف هو توقيع إيجل، لكن لا يمكن معرفة إن كان أحدث من النسخة المثبّتة.")
    UpdateCheck.Verdict.OTHER_APP -> tr("هذا الملف تطبيق آخر، وليس إيجل. لا تثبّته على أنه تحديث.")
    UpdateCheck.Verdict.OTHER_SIGNER -> tr("هذا الملف يحمل اسم إيجل، لكن توقيعه مختلف. لا تثبّته.")
    UpdateCheck.Verdict.UNREADABLE -> tr("هذا الملف تالف أو تغيّر بعد توقيعه، أو ليس تطبيقاً. لا تثبّته.")
}

package org.ecangi.agent.cleanv2.components

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.ecangi.agent.cleanv2.offMain
import org.ecangi.agent.cleanv2.rememberMainScope
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.library.LibraryCopies
import org.ecangi.agent.iaaa.library.LibraryRoom
import org.ecangi.agent.iaaa.library.LibraryRow
import org.ecangi.agent.iaaa.library.ResearchLibrary

@Composable
internal fun libraryCopies(library: ResearchLibrary, rows: List<LibraryRow>, changed: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberMainScope()
    var version by remember { mutableStateOf(0) }
    var state by remember { mutableStateOf<LibraryCopies.State?>(null) }
    var bytes by remember { mutableStateOf(0L) }
    var secret by remember { mutableStateOf("") }
    var said by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }
    var agreeing by remember { mutableStateOf<LibraryRoom.Offer?>(null) }
    LaunchedEffect(version, rows) {
        offMain { LibraryCopies.state(context) to library.bytes() }.let { (now, size) -> state = now; bytes = size }
    }
    fun work(job: suspend () -> String?) {
        working = true; said = null
        scope.launch {
            said = offMain { runCatching { job() }.getOrElse { tr("لم يتم. حاول مرة أخرى.") } }
            working = false; version++; changed()
        }
    }
    fun typed() = secret.toCharArray().also { secret = "" }
    fun restore(from: Uri?) {
        val word = typed()
        work { LibraryCopyWords.restored(LibraryCopies.restore(context, from, word)) }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree: Uri? ->
        if (tree != null) restore(tree)
    }
    val busy = WhyNot.working(working)
    val ready = !working && secret.isNotBlank()
    val noWord = WhyNot.first(working to WhyNot.WORKING, secret.isBlank() to tr("اكتب كلمة السر أولاً"))
    Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) {
        state?.let { howTheyStand(it) }
        said?.let { Text(it, Modifier.announced(), color = MaterialTheme.colorScheme.primary) }
        TextButton(enabled = !working, modifier = Modifier.why(busy).testTag("library-copy-now"),
            onClick = { work { if (LibraryCopies.run(context)) tr("تم الحفظ") else null } }) { Text(tr("انسخ الآن")) }
        OutlinedTextField(secret, { secret = it }, Modifier.fillMaxWidth(), label =
            { Text(tr("كلمة سر النسخة أو رمز الاستعادة")) },
            visualTransformation = PasswordVisualTransformation(), singleLine = true)
        TextButton(enabled = ready, modifier = Modifier.why(noWord).testTag("library-try"),
            onClick = {
            typed().let { word -> work { LibraryCopies.trial(context, word).let { (ok, all) -> LibraryCopyWords.trial(
                ok, all) } } }
        }) { Text(tr("جرّب الاستعادة دون تغيير شيء")) }
        TextButton(enabled = ready, modifier = Modifier.why(noWord), onClick =
            { pick.launch(null) }) { Text(tr("استعد المكتبة من مجلد")) }
        TextButton(enabled = ready, modifier = Modifier.why(noWord), onClick = { restore(null) }) { Text(tr("استعد المكتبة من النسخة داخل Eagle")) }
        Text(tr("المساحة"), Modifier.asHeading(), style = MaterialTheme.typography.titleSmall)
        Text(tr("تأخذ المكتبة %s من الهاتف. لا حدّ أعلى لها، ولا يُحذف منها شيء دون موافقتك.", LibraryRoom.size(bytes)))
        offers(rows, working) { agreeing = it }
    }
    agreeing?.let { offer ->
        doYouAgree(offer, { agreeing = null }) { agreeing = null; work { LibraryRoom.agreed(library, offer); tr("تم") } }
    }
}

@Composable
private fun doYouAgree(offer: LibraryRoom.Offer, no: () -> Unit, yes: () -> Unit) =
    AlertDialog(onDismissRequest = no, title = { Text(tr("هل توافق؟")) },
        text = { Text(LibraryCopyWords.offer(offer) + if (offer.way == LibraryRoom.Way.PAGES) "\n\n" +
            tr("لا يمكن التراجع عن هذا.") else "") },
        confirmButton = { TextButton(onClick = yes) { Text(tr("أوافق")) } },
        dismissButton = { TextButton(onClick = no) { Text(tr("إلغاء")) } })

@Composable
private fun howTheyStand(state: LibraryCopies.State) {
    Text(LibraryCopyWords.state(state))
    Text(LibraryCopyWords.proven(state.provenAt), style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun offers(rows: List<LibraryRow>, working: Boolean, choose: (LibraryRoom.Offer) -> Unit) =
    LibraryRoom.offers(rows, System.currentTimeMillis()).forEach { offer ->
        TextButton(enabled = !working, modifier = Modifier.why(WhyNot.working(working)),
            onClick = { choose(offer) }) { Text(LibraryCopyWords.offer(offer)) }
    }

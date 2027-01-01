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
import org.ecangi.agent.iaaa.diag.Stamp
import org.ecangi.agent.iaaa.library.LibraryBackup
import org.ecangi.agent.iaaa.library.LibraryCopies
import org.ecangi.agent.iaaa.library.LibraryRoom
import org.ecangi.agent.iaaa.library.LibraryRow
import org.ecangi.agent.iaaa.library.ResearchLibrary

/** What he reads about the library's copies: pure words, tested apart from the screen. */
internal object LibraryCopyWords {
    fun state(s: LibraryCopies.State): String = when {
        s.trouble == LibraryCopies.Trouble.NO_CREDENTIAL -> tr("لا نسخة للمكتبة بعد: ضع أولاً كلمة سر للنسخ من «الذاكرة والنسخ الاحتياطي».")
        s.trouble == LibraryCopies.Trouble.PHONE_FULL -> tr("لم تكتمل آخر نسخة لأن المكان ممتلئ. آخر نسخة سليمة باقية.")
        s.trouble == LibraryCopies.Trouble.FAILED -> tr("لم تكتمل آخر نسخة. آخر نسخة سليمة باقية، وسأحاول من جديد.")
        s.okAt == 0L -> tr("لم تُنسخ المكتبة بعد. تُنسخ وحدها كل 12 ساعة.")
        s.outside -> tr("آخر نسخة: %s، في المجلد الذي اخترته. عدد ملفاتها: %s.", Stamp.full(s.okAt), s.parts)
        else -> tr("آخر نسخة: %s، لكنها داخل Eagle فقط وتضيع إذا حُذف التطبيق. اختر مجلداً من «الذاكرة والنسخ الاحتياطي».", Stamp.full(s.okAt))
    }

    fun proven(at: Long): String = if (at == 0L) tr("لم تُجرَّب استعادتها بعد.") else tr("جُرّبت استعادتها كاملة: %s", Stamp.full(at))

    fun trial(proven: Int, all: Int): String =
        if (all == 0) tr("لا بحوث في المكتبة بعد، فلا شيء يُجرَّب الآن.")
        else if (proven == all) tr("التجربة ناجحة: عادت كل البحوث (%s) حرفاً بحرف.", all)
        else tr("عاد %s من %s. اضغط «انسخ الآن» ثم جرّب من جديد، وتأكد من كلمة السر.", proven, all)

    fun restored(r: LibraryBackup.Restored?): String = when {
        r == null -> tr("لا نسخة مكتبة هنا تُفتح بهذه الكلمة.")
        r.partial -> tr("النسخة ناقصة: بعض ملفاتها ليس في هذا المكان. عاد %s من البحوث، وكان %s معك أصلاً.", r.added, r.known)
        r.damaged > 0 -> tr("عاد %s من البحوث، وكان %s معك أصلاً، و%s من الملفات تالف لم يُفتح.", r.added, r.known, r.damaged)
        else -> tr("عاد %s من البحوث، وكان %s معك أصلاً.", r.added, r.known)
    }

    fun offer(o: LibraryRoom.Offer): String = when (o.way) {
        LibraryRoom.Way.PAGES -> tr("حذف نصوص صفحات لم تُستعمل منذ 3 أشهر (%s بحث، %s). تبقى التقارير واقتباساتها.", o.ids.size, LibraryRoom.size(o.chars))
        LibraryRoom.Way.OLD -> tr("نقل بحوث لم تُفتح منذ سنة إلى السلة (%s بحث، %s).", o.ids.size, LibraryRoom.size(o.chars))
    }
}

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
    LaunchedEffect(version, rows) { offMain { LibraryCopies.state(context) to library.bytes() }.let { state = it.first; bytes = it.second } }
    fun work(job: suspend () -> String?) {
        working = true; said = null
        scope.launch {
            said = offMain { runCatching { job() }.getOrElse { tr("لم يتم. حاول مرة أخرى.") } }
            working = false; version++; changed()
        }
    }
    fun typed() = secret.toCharArray().also { secret = "" }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree: Uri? ->
        if (tree != null) typed().let { word -> work { LibraryCopyWords.restored(LibraryCopies.restore(context, tree, word)) } }
    }
    val busy = WhyNot.working(working)
    val noWord = WhyNot.first(working to WhyNot.WORKING, secret.isBlank() to tr("اكتب كلمة السر أولاً"))
    Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) {
        state?.let { Text(LibraryCopyWords.state(it)); Text(LibraryCopyWords.proven(it.provenAt), style = MaterialTheme.typography.bodySmall) }
        said?.let { Text(it, Modifier.announced(), color = MaterialTheme.colorScheme.primary) }
        TextButton(enabled = !working, modifier = Modifier.why(busy).testTag("library-copy-now"),
            onClick = { work { if (LibraryCopies.run(context)) tr("تم الحفظ") else null } }) { Text(tr("انسخ الآن")) }
        OutlinedTextField(secret, { secret = it }, Modifier.fillMaxWidth(), label = { Text(tr("كلمة سر النسخة أو رمز الاستعادة")) },
            visualTransformation = PasswordVisualTransformation(), singleLine = true)
        TextButton(enabled = !working && secret.isNotBlank(), modifier = Modifier.why(noWord).testTag("library-try"), onClick = {
            typed().let { word -> work { LibraryCopies.trial(context, word).let { (ok, all) -> LibraryCopyWords.trial(ok, all) } } }
        }) { Text(tr("جرّب الاستعادة دون تغيير شيء")) }
        TextButton(enabled = !working && secret.isNotBlank(), modifier = Modifier.why(noWord), onClick = { pick.launch(null) }) { Text(tr("استعد المكتبة من مجلد")) }
        TextButton(enabled = !working && secret.isNotBlank(), modifier = Modifier.why(noWord), onClick = {
            typed().let { word -> work { LibraryCopyWords.restored(LibraryCopies.restore(context, null, word)) } }
        }) { Text(tr("استعد المكتبة من النسخة داخل Eagle")) }
        Text(tr("المساحة"), Modifier.asHeading(), style = MaterialTheme.typography.titleSmall)
        Text(tr("تأخذ المكتبة %s من الهاتف. لا حدّ أعلى لها، ولا يُحذف منها شيء دون موافقتك.", LibraryRoom.size(bytes)))
        LibraryRoom.offers(rows, System.currentTimeMillis()).forEach { offer ->
            TextButton(enabled = !working, modifier = Modifier.why(busy), onClick = { agreeing = offer }) { Text(LibraryCopyWords.offer(offer)) }
        }
    }
    agreeing?.let { offer ->
        AlertDialog(onDismissRequest = { agreeing = null }, title = { Text(tr("هل توافق؟")) },
            text = { Text(LibraryCopyWords.offer(offer) + if (offer.way == LibraryRoom.Way.PAGES) "\n\n" + tr("لا يمكن التراجع عن هذا.") else "") },
            confirmButton = { TextButton(onClick = { agreeing = null; work { LibraryRoom.agreed(library, offer); tr("تم") } }) { Text(tr("أوافق")) } },
            dismissButton = { TextButton(onClick = { agreeing = null }) { Text(tr("إلغاء")) } })
    }
}

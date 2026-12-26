package org.ecangi.agent.cleanv2

import android.content.Context
import android.content.Intent
import android.os.storage.StorageManager
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.perf.PhoneRoom

/** A phone with no free space: said before something is lost, and named as the reason when a save failed. */
internal object PhoneFull {
    fun bar(): String = tr("مساحة الهاتف تكاد تمتلئ. قد لا تُحفظ المحادثات والملفات الجديدة.")

    /** Why the chat was not saved, as far as the phone says. */
    fun notSaved(low: Boolean): String =
        if (low) tr("لم تُحفظ المحادثة لأن مساحة الهاتف ممتلئة. أفرغ بعض المساحة ولا تغلق Eagle قبل ذلك.")
        else tr("تعذّر حفظ المحادثة على الهاتف.")

    fun notSaved(context: Context): String = notSaved(PhoneRoom.low(context.filesDir))

    /** The phone's own page for freeing space. */
    fun free(context: Context): Boolean = runCatching {
        context.startActivity(Intent(StorageManager.ACTION_MANAGE_STORAGE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.isSuccess
}

/** Looks at the free space when the chat opens and after each answer. */
@Composable
internal fun phoneFullBar(busy: Boolean) {
    val context = LocalContext.current
    var low by remember { mutableStateOf(false) }
    LaunchedEffect(busy) { low = withContext(Dispatchers.IO) { PhoneRoom.low(context.filesDir) } }
    if (low) Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(PhoneFull.bar(), Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        TextButton(onClick = { PhoneFull.free(context) }) { Text(tr("إفراغ مساحة")) }
    }
}

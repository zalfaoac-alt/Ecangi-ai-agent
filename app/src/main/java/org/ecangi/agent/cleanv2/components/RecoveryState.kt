package org.ecangi.agent.cleanv2.components

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ecangi.agent.R
import org.ecangi.agent.iaaa.deepmemory.BackupTarget
import org.ecangi.agent.iaaa.deepmemory.Credential
import org.ecangi.agent.iaaa.deepmemory.MemoryBackup

/** What the screen holds between taps. The new code and the typed secret live only here and only while it is open. */
internal class RecoveryState(private val context: Context, private val scope: CoroutineScope,
                             private val say: (Int, Array<out Any>) -> String) {
    var view by mutableStateOf<RecoveryView?>(null)
    var notice by mutableStateOf("")
    var busy by mutableStateOf(false)
    var code by mutableStateOf("")
    var typed by mutableStateOf("")

    fun text(id: Int, vararg args: Any) = say(id, args)
    fun secret() = typed.toCharArray().also { typed = "" }

    /** Runs one action off the main thread; [block] returns the sentence to show ("" = none). */
    fun run(onError: Int = R.string.recovery_failed, block: suspend () -> String) {
        if (busy) return
        busy = true
        scope.launch {
            notice = try {
                withContext(Dispatchers.IO) { block() }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                text(onError)
            }
            view = withContext(Dispatchers.IO) { RecoveryActions.view(context) }
            busy = false
        }
    }

    fun newCode(c: Credential) = run { code = RecoveryActions.newCode(context, c); "" }
    fun check() = secret().let { s ->
        run(R.string.recovery_check_bad) {
            val opened = MemoryBackup.checkCredential(context, s)
            code = ""
            text(R.string.recovery_check_ok, text(RecoveryText.of(opened)))
        }
    }

    /** The offline file is written once; the other places go on being updated. */
    fun choose(t: BackupTarget, uris: List<Uri>) = run {
        done(if (t == BackupTarget.OFFLINE) MemoryBackup.saveOffline(context, uris.first())
            else RecoveryActions.choose(context, t, uris))
    }

    fun saveNow() = run { done(MemoryBackup.autoBackup(context, everywhere = true)) }
    fun prepare(uri: Uri?) = secret().let { s ->
        run { RecoveryActions.prepareAfterLoss(context, uri, s); text(R.string.recovery_lost_done) }
    }

    fun restoreHere() = secret().let { s ->
        run { RecoveryActions.restoreFromPhone(context, s); text(R.string.recovery_done) }
    }

    private fun done(ok: Boolean) = text(if (ok) R.string.recovery_done else R.string.recovery_failed)
}

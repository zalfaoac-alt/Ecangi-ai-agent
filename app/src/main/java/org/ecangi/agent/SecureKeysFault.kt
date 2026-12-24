package org.ecangi.agent

import android.security.keystore.KeyPermanentlyInvalidatedException
import java.security.GeneralSecurityException
import javax.crypto.AEADBadTagException

/**
 * Opens the encrypted key file. By itself it empties the file only on proof that it can never be opened again: twice in
 * a row, its content does not belong to this phone's key, or Android says that key is destroyed. Any other fault may
 * pass (Android also reports a busy Keystore as an "unrecoverable" key), so the file is left alone and the keys are
 * only unavailable for now. If such a fault never passes, the owner's own act of entering a key starts afresh.
 */
internal object SecureKeysFault {
    private const val MAX_CAUSES = 10

    fun permanent(fault: Throwable): Boolean = generateSequence(fault) { it.cause }.take(MAX_CAUSES).any {
        it is AEADBadTagException || it is KeyPermanentlyInvalidatedException
    }

    /**
     * null = not available now. [fault] hears each failure; [reset] empties the file and says whether it did.
     * [entering]: the owner is saving a new key right now, so a lasting key fault may not lock him out for good.
     */
    fun <T : Any> open(create: () -> T, reset: () -> Boolean, pause: () -> Unit, fault: (Throwable) -> Unit,
                       entering: Boolean = false): T? {
        fun attempt() = runCatching(create).onFailure(fault)
        fun lost(e: Throwable?) = e != null && (permanent(e) || entering && e is GeneralSecurityException)
        val first = attempt()
        if (first.isSuccess) return first.getOrNull()
        pause()
        val second = attempt()
        val gone = lost(first.exceptionOrNull()) && lost(second.exceptionOrNull())
        return if (gone && reset()) attempt().getOrNull() else second.getOrNull()
    }
}

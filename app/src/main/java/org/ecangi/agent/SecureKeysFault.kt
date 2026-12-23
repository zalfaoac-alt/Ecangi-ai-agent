package org.ecangi.agent

import android.security.keystore.KeyPermanentlyInvalidatedException
import java.security.UnrecoverableKeyException
import javax.crypto.AEADBadTagException

/**
 * Opens the encrypted key file. It is emptied only when it can never be opened again (its Android key was replaced or
 * destroyed). A Keystore that is merely busy or failing now is tried once more and otherwise left alone: emptying the
 * file then would erase every key and the Gmail login for a fault that passes by itself.
 */
internal object SecureKeysFault {
    private const val MAX_CAUSES = 10

    fun permanent(fault: Throwable): Boolean = generateSequence(fault) { it.cause }.take(MAX_CAUSES).any {
        it is AEADBadTagException || it is UnrecoverableKeyException || it is KeyPermanentlyInvalidatedException
    }

    /** null = not available now. [fault] hears each failure; [reset] empties the file and says whether it did. */
    fun <T : Any> open(create: () -> T, reset: () -> Boolean, pause: () -> Unit, fault: (Throwable) -> Unit): T? {
        fun attempt() = runCatching(create).onFailure(fault)
        val first = attempt()
        val last = if (first.exceptionOrNull()?.let(::permanent) == false) { pause(); attempt() } else first
        val lost = last.exceptionOrNull()?.let(::permanent) == true
        return if (lost && reset()) attempt().getOrNull() else last.getOrNull()
    }
}

package org.ecangi.agent.iaaa.deepmemory

import java.security.InvalidKeyException
import java.security.ProviderException
import javax.crypto.BadPaddingException
import javax.crypto.IllegalBlockSizeException

/**
 * The phone's key store did not do its work now, for example because an older phone ended a long piece of work to
 * serve another one. That says nothing about the record: it is neither set aside nor replaced by its previous version.
 */
class KeyRefused(cause: Throwable) :
    SecureJson.Damaged("the phone's key store did not answer; the record is kept as it is", cause) {
    companion object {
        private const val TRIES = 3
        private const val PAUSE_MS = 40L
        private const val CAUSES = 8

        /** Bytes that fail their seal are damaged ([BadPaddingException] and its kinds); a failing store is not. */
        internal fun isRefusal(e: Throwable): Boolean {
            val chain = generateSequence(e) { it.cause }.take(CAUSES).toList()
            return chain.none { it is BadPaddingException } &&
                chain.any { it is ProviderException || it is InvalidKeyException || it is IllegalBlockSizeException }
        }

        /** Does [work] with the key, asking again when the key store refused. Damage is reported at once. */
        internal fun <T> asking(work: () -> T): T {
            repeat(TRIES - 1) {
                val done = runCatching(work)
                if (done.exceptionOrNull()?.let(::isRefusal) != true) return done.getOrThrow()
                Thread.sleep(PAUSE_MS)
            }
            return runCatching(work).getOrElse { throw if (isRefusal(it)) KeyRefused(it) else it }
        }
    }
}

/** Whether a record opened. A refusal is thrown on, so no caller takes it for damage. */
internal fun Result<*>.opened(): Boolean {
    (exceptionOrNull() as? KeyRefused)?.let { throw it }
    return isSuccess
}

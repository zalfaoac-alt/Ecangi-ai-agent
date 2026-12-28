package org.ecangi.agent.iaaa.deepmemory

import java.security.MessageDigest
import java.security.SecureRandom

/**
 * A recovery code the owner writes on paper: 160 random bits and 20 check bits, in letters and digits that cannot be
 * mistaken for each other. It opens the encrypted backup without the passphrase. It is never stored, sent or logged.
 */
internal object RecoveryCode {
    /** Crockford's base 32: no I, L, O or U. */
    private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
    private const val PREFIX = "EAGLE"
    private const val BODY = 32
    private const val CHECK = 4
    private const val GROUP = 4
    private const val DECIMAL = 10

    fun create(random: SecureRandom = SecureRandom()): String {
        val body = String(CharArray(BODY) { ALPHABET[random.nextInt(ALPHABET.length)] })
        return PREFIX + "-" + (body + check(body)).chunked(GROUP).joinToString("-")
    }

    private fun check(body: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(body.toByteArray(Charsets.US_ASCII))
        return String(CharArray(CHECK) { ALPHABET[digest[it].toUByte().toInt() % ALPHABET.length] })
    }

    /** The code's own characters, whatever spaces, dashes, case or digits he typed; null = not a whole code. */
    fun normalize(typed: CharArray): CharArray? {
        val compact = typed.map { c ->
            Character.digit(c, DECIMAL).takeIf { it >= 0 }?.digitToChar() ?: c.uppercaseChar()
        }.filter { it.isLetterOrDigit() }.joinToString("")
        // A bare code can begin with the alias EAGLE (L stands for 1). Only discard a label
        // if the full length proves that it is outside the actual body and check characters.
        val unlabelled = if (compact.length == PREFIX.length + BODY + CHECK) compact.removePrefix(PREFIX) else compact
        val plain = unlabelled.replace('O', '0').replace('I', '1').replace('L', '1')
        val body = plain.take(BODY)
        val whole = plain.length == BODY + CHECK && plain.all { it in ALPHABET } && plain.drop(BODY) == check(body)
        return if (whole) body.toCharArray() else null
    }
}

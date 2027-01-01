package org.ecangi.agent.iaaa.deepmemory

/** Proves one credential by really opening a backup with it, the way a new phone would, before he depends on it. */
internal object RecoveryRehearsal {
    /** Returns the credential that opened it. Throws when the secret is wrong or no current copy exists. */
    fun run(ring: RecoveryKeyring, place: PhonePlace, secret: CharArray, now: Long = System.currentTimeMillis()) =
        try { check(ring, place, secret, now) } finally { secret.fill('\u0000') }

    private fun check(ring: RecoveryKeyring, place: PhonePlace, secret: CharArray, now: Long): Credential {
        val state = checkNotNull(ring.state()) { "no recovery credentials" }
        val copy = checkNotNull(place.newest(state.header.id) ?: place.newest()) { "no backup yet" }
        val bytes = checkNotNull(place.read(copy.name)) { "backup disappeared before rehearsal" }
        val opened = BackupEnvelope.open(secret, bytes)
        val current = state.header.slots.single { it.credential == opened.credential }
        val inFile = opened.header.slots.single { it.credential == opened.credential }
        check(current.salt.contentEquals(inFile.salt)) { "this credential was replaced" }
        // The same records come out as with the phone's own key, and they are a restorable memory.
        check(opened.plain.contentEquals(BackupEnvelope.openWithKey(state.key, bytes))) { "backup content differs" }
        MemoryRestoreInput.parse(String(opened.plain, Charsets.UTF_8))
        check(ring.markVerified(opened.credential, now, opened)) { "the check could not be saved" }
        return opened.credential
    }
}

package org.ecangi.agent.iaaa.deepmemory

/**
 * How he likes Eagle to work: the form of an answer, its length, its sources, the way a research is done. One current
 * value for each subject, kept with his profile, so he sees and edits it like any other line. What he said himself
 * holds at once and replaces what he said before (the old wording stays in its history); what the mind only noticed is
 * applied too, marked as noticed, until he confirms it or says otherwise.
 */
internal object Preferences {
    private const val PREFIX = "pref:"
    private val GAPS = Regex("[^\\p{L}\\p{N}]+")

    fun isOne(f: FactStore.Fact): Boolean = f.slot.startsWith(PREFIX)
    fun subject(f: FactStore.Fact): String = f.slot.removePrefix(PREFIX)
    fun slot(subject: String): String? = GAPS.replace(subject.lowercase(java.util.Locale.ROOT), "_").trim('_').takeIf {
        it.isNotEmpty() }?.let { PREFIX + it }

    fun said(store: FactStore, subject: String, text: String, now: Long = System.currentTimeMillis()): FactStore.Fact? {
        val slot = slot(subject) ?: return null
        val old = current(store, slot)
        return if (old == null) store.upsertSlot(slot, text, FactStore.Kind.PROFILE, now)
            else store.update(old.id, text, source = "owner", now = now, byOwner = true)
    }

    fun noticed(store: FactStore, subject: String, text: String, now: Long =
        System.currentTimeMillis()): FactStore.Fact? {
        val slot = slot(subject) ?: return null
        val old = current(store, slot)
        return when {
            old == null -> if (store.deletedByOwner(text)) null else
                store.add(text, FactStore.Kind.PROFILE, "model", now, slot = slot)
            // His own word about this subject stands; a guess never doubts it.
            old.status == FactStore.Status.CONFIRMED -> null
            else -> store.update(old.id, text, source = "model", now = now, byOwner = false)
        }
    }

    private fun current(store: FactStore, slot: String): FactStore.Fact? =
        store.profile().filter { it.slot == slot && !it.trashed }.maxByOrNull {
            it.status == FactStore.Status.CONFIRMED }
}

package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.iaaa.deepmemory.FactStore.Fact
import org.ecangi.agent.iaaa.deepmemory.FactStore.Status

/**
 * The rarer right results of a restore, judged after all records were seen: his own older word over a guess of this
 * phone, a deletion that this phone does not follow, a note-derived fact he has said himself, a record that was only
 * marked private. Without them a correct restore would stay unfinished for ever. It judges the result by what may never
 * happen (his word lost, a guess in its place, a deletion undone) and never asks the merge what it did.
 */
internal class FactRestoreCases(private val here: List<Fact>, private val incoming: List<Fact>, private val base: Base) {
    /** What the checkpoint says of this phone before the restore; it holds no words, only their prints. */
    interface Base {
        fun updated(id: String): Long?
        fun state(id: String): String?
        fun saidBefore(id: String, f: Fact): Boolean
        fun retained(f: Fact): Boolean
        fun settled(f: Fact, by: Fact): Boolean
        /** A time no clock can have yet: it is stored as the time of this phone. */
        fun ahead(time: Long): Boolean
    }

    private val byId = here.associateBy { it.id }
    private val sent = incoming.associateBy { it.id }

    fun lawful(i: Fact): Boolean {
        val mine = byId[i.id]
        val before = base.updated(i.id)
        return if (before != null) mine != null && explained(mine) && sameRecord(i, mine, before)
            else if (mine != null) came(mine, i) || strengthened(mine, i) || waitingBeside(mine, i)
            else here.any { covers(it, i) && explained(it) }
    }

    /** A record of this phone after the restore is as it was, or became what a record of the backup says. */
    fun explained(f: Fact): Boolean = (if (base.updated(f.id) == null) arrived(f) else kept(f)) || replaced(f) || raised(f) ||
        incoming.any { base.settled(f, it) && byId[it.id]?.let { parent -> came(parent, it) } == true }

    /** New here: a record of the backup, or a guess that waits beside his own word. */
    private fun arrived(f: Fact): Boolean = f.contradicts.isNotEmpty() && f.status != Status.CONFIRMED || incoming.any {
        sameWords(f, it) && f.status == it.status && f.trashed == it.trashed && ChatProject.sameScope(f.project, it.project)
    }

    private fun sameRecord(i: Fact, mine: Fact, before: Long): Boolean = when {
        // Nothing he deleted comes back, and a guess about it is not kept either.
        base.ahead(i.updated) || mine.erased || mine.trashed && guess(i) -> true
        i.erased -> i.updated <= before
        wins(i, before) && !(guess(i) && raised(mine)) -> came(mine, i) || strengthened(mine, i)
        else -> says(mine, i) || here.any { sameWords(it, i) && ChatProject.sameScope(it.project, mine.project) }
    }

    /** His own word outweighs a guess, whichever is newer; between equals the newer one stays. */
    private fun wins(i: Fact, before: Long): Boolean {
        val state = base.state(i.id)
        val wasSure = state.orEmpty().startsWith("CONFIRMED:")
        val wasGuess = state == "PROVISIONAL:false" || state == "CONTRADICTED:false"
        val sure = i.status == Status.CONFIRMED && !i.erased
        return if (i.updated > before) !(wasSure && guess(i)) else wasGuess && sure
    }

    private fun replaced(f: Fact): Boolean {
        val i = sent[f.id] ?: return false
        val before = base.updated(f.id) ?: return false
        return wins(i, before) && !base.ahead(i.updated) && (came(f, i) || strengthened(f, i)) && wordsKept(f)
    }

    /** His own words from the backup made a guess, or a fact taken from a note, his own. */
    private fun raised(f: Fact): Boolean = base.saidBefore(f.id, f) && when (base.state(f.id)) {
        "PROVISIONAL:false" -> confirmed(f)
        "CONFIRMED:false" -> f.origin.isEmpty() && confirmed(f)
        else -> false
    }

    /** A guess, or a fact from a note, that another record of the backup confirms in his own words. */
    private fun strengthened(f: Fact, i: Fact) = (guess(i) || i.origin.isNotEmpty() && f.origin.isEmpty()) &&
        sameWords(f, i) && confirmed(f)

    private fun confirmed(f: Fact): Boolean = f.status == Status.CONFIRMED && !f.trashed && incoming.any {
        it.status == Status.CONFIRMED && !it.trashed && sameWords(f, it) && ChatProject.sameScope(f.project, it.project) &&
            f.source == it.source && f.origin == it.origin && (f.updated >= it.updated || base.ahead(it.updated))
    }

    /** The wording this phone had is still there: in the record, in its history, or in a doubt beside it. */
    private fun wordsKept(f: Fact): Boolean = f.erased || f.trashed && base.state(f.id) == "PROVISIONAL:false" || base.saidBefore(f.id, f) ||
        said(f, f.id) || here.any {
            (it.contradicts == f.id || it.trashed && ChatProject.sameScope(it.project, f.project)) && base.saidBefore(f.id, it) ||
                // He had deleted these words, and that record has since become another one.
                base.state(it.id).orEmpty().endsWith(":true") && said(it, f.id)
        }

    private fun said(f: Fact, id: String) = f.history.any { base.saidBefore(id, f.copy(text = it.text)) }

    /** Unchanged, but for the private mark or the kind that its other copy gave it. */
    private fun kept(f: Fact): Boolean {
        val copies = incoming.filter { it.id == f.id || sameWords(it, f) }
        val marks = if (f.sensitive && copies.any { it.sensitive }) listOf(true, false) else listOf(f.sensitive)
        val kinds = if (copies.any { it.kind == f.kind }) FactStore.Kind.entries else listOf(f.kind)
        return marks.any { mark -> kinds.any { base.retained(f.copy(sensitive = mark, kind = it)) } }
    }

    /** A record without one of its own here: the same words stand in its project or in general, no less sure. */
    private fun covers(f: Fact, i: Fact): Boolean = sameWords(f, i) &&
        (ChatProject.sameScope(f.project, i.project) || f.project.isEmpty() && !f.trashed) &&
        (f.trashed || i.trashed || i.status != Status.CONFIRMED || f.status == Status.CONFIRMED)

    private fun came(f: Fact, i: Fact): Boolean = f.text == i.text && f.status == i.status && f.trashed == i.trashed &&
        f.source == i.source && f.origin == i.origin && f.slot == i.slot && f.contradicts == i.contradicts &&
        (f.sensitive || !i.sensitive) && ChatProject.sameScope(f.project, i.project) &&
        (f.updated == i.updated || base.ahead(i.updated) && !base.ahead(f.updated))
}

/** The same guess beside the same fact, on both phones: whether it still waits or was answered may differ. */
private fun waitingBeside(f: Fact, i: Fact) = f.contradicts.isNotEmpty() && f.contradicts == i.contradicts &&
    sameWords(f, i) && f.status != Status.CONFIRMED && i.status != Status.CONFIRMED

private fun says(f: Fact, i: Fact) = sameWords(f, i) || f.history.any { it.text == i.text }
private fun guess(f: Fact) = !f.trashed && (f.status == Status.PROVISIONAL || f.status == Status.CONTRADICTED)
private fun sameWords(a: Fact, b: Fact) = FactStore.norm(a.text) == FactStore.norm(b.text)

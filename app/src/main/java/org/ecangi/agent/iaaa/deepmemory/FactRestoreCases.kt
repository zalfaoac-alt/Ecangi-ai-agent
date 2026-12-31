package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.iaaa.deepmemory.FactStore.Fact
import org.ecangi.agent.iaaa.deepmemory.FactStore.Status

/**
 * The rarer right results of a restore, judged after all records were seen: his own older word over a guess of this
 * phone, a deletion that this phone does not follow, a note-derived fact he has said himself, a record that was only
 * marked private. Without them a correct restore would stay unfinished for ever. It judges the result by what may never
 * happen (his word lost, a guess in its place, a deletion undone) and never asks the merge what it did.
 */
internal class FactRestoreCases(
    private val here: List<Fact>, private val incoming: List<Fact>, private val base: Base
) {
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
            else if (mine != null) took(mine, i) || strengthened(mine, i) || waitingBeside(mine, i)
            else here.any { covers(it, i) && explained(it) }
    }

    /** A record of this phone after the restore is as it was, or became what a record of the backup says. */
    fun explained(f: Fact): Boolean = replaced(f) || raised(f) ||
        (if (base.updated(f.id) == null) incoming.any { f.arrivedAs(it) } else kept(f)) ||
        incoming.any { base.settled(f, it) && byId[it.id]?.let { parent -> took(parent, it) } == true }

    private fun sameRecord(i: Fact, mine: Fact, before: Long): Boolean = when {
        // Nothing he deleted comes back, and a guess about it is not kept either.
        base.ahead(i.updated) || mine.erased || mine.trashed && guess(i) -> true
        i.erased -> i.updated <= before
        base.wins(i, before) && !(guess(i) && raised(mine)) -> took(mine, i) || strengthened(mine, i)
        else -> says(mine, i) || here.any { sameWords(it, i) && it.beside(mine) }
    }

    private fun replaced(f: Fact): Boolean {
        val i = sent[f.id]
        val before = base.updated(f.id)
        return i != null && before != null && base.wins(i, before) && !base.ahead(i.updated) &&
            (took(f, i) || strengthened(f, i)) && wordsKept(f)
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
        it.status == Status.CONFIRMED && !it.trashed && sameWords(f, it) && f.beside(it) &&
            f.source == it.source && f.origin == it.origin && (f.updated >= it.updated || base.ahead(it.updated))
    }

    /** The wording this phone had is still there: in the record, in its history, or in a doubt beside it. */
    private fun wordsKept(f: Fact): Boolean = f.erased || f.trashed && base.state(f.id) == "PROVISIONAL:false" ||
        base.saidBefore(f.id, f) || base.said(f, f.id) || here.any {
            (it.contradicts == f.id || it.trashed && it.beside(f)) && base.saidBefore(f.id, it) ||
                // He had deleted these words, and that record has since become another one.
                base.state(it.id).orEmpty().endsWith(":true") && base.said(it, f.id)
        }

    /** Private when that copy is; a mark it does not have must come from this phone or from another copy. */
    private fun took(f: Fact, i: Fact): Boolean = base.same(f, i) && (f.sensitive == i.sensitive || f.sensitive &&
        (base.updated(f.id) != null || incoming.any { it.sensitive && sameWords(it, f) }))

    /** Unchanged, but for the private mark or the kind that its other copy gave it. */
    private fun kept(f: Fact): Boolean {
        val copies = incoming.filter { it.id == f.id || sameWords(it, f) }
        val marks = if (f.sensitive && copies.any { it.sensitive }) listOf(true, false) else listOf(f.sensitive)
        val kinds = if (copies.any { it.kind == f.kind }) FactStore.Kind.entries else listOf(f.kind)
        return marks.any { mark -> kinds.any { base.retained(f.copy(sensitive = mark, kind = it)) } }
    }
}

/** The same guess beside the same fact, on both phones: whether it still waits or was answered may differ. */
private fun waitingBeside(f: Fact, i: Fact) = f.contradicts.isNotEmpty() && f.contradicts == i.contradicts &&
    sameWords(f, i) && f.status != Status.CONFIRMED && i.status != Status.CONFIRMED

private fun says(f: Fact, i: Fact) = sameWords(f, i) || f.history.any { it.text == i.text }
private fun guess(f: Fact) = !f.trashed && (f.status == Status.PROVISIONAL || f.status == Status.CONTRADICTED)
private fun sameWords(a: Fact, b: Fact) = FactStore.norm(a.text) == FactStore.norm(b.text)

private fun Fact.beside(other: Fact) = ChatProject.sameScope(project, other.project)

/** New here: a record of the backup, or a guess that waits beside his own word. */
private fun Fact.arrivedAs(i: Fact) = contradicts.isNotEmpty() && status != Status.CONFIRMED ||
    sameWords(this, i) && status == i.status && trashed == i.trashed && beside(i)

/** A record without one of its own here: the same words stand in its project or in general, no less sure. */
private fun covers(f: Fact, i: Fact): Boolean = sameWords(f, i) && (f.beside(i) || f.project.isEmpty() && !f.trashed) &&
    (f.trashed || i.trashed || i.status != Status.CONFIRMED || f.status == Status.CONFIRMED)

private fun FactRestoreCases.Base.said(f: Fact, id: String) = f.history.any { saidBefore(id, f.copy(text = it.text)) }

private fun FactRestoreCases.Base.same(f: Fact, i: Fact): Boolean =
    listOf(f.text, f.status, f.trashed, f.source, f.origin, f.slot, f.contradicts) ==
        listOf(i.text, i.status, i.trashed, i.source, i.origin, i.slot, i.contradicts) &&
        f.beside(i) &&
        (f.updated == i.updated || ahead(i.updated) && !ahead(f.updated))

/** His own word outweighs a guess, whichever is newer; between equals the newer one stays. */
private fun FactRestoreCases.Base.wins(i: Fact, before: Long): Boolean {
    val state = state(i.id)
    val wasSure = state.orEmpty().startsWith("CONFIRMED:")
    val wasGuess = state == "PROVISIONAL:false" || state == "CONTRADICTED:false"
    val sure = i.status == Status.CONFIRMED && !i.erased
    return if (i.updated > before) !(wasSure && guess(i)) else wasGuess && sure
}

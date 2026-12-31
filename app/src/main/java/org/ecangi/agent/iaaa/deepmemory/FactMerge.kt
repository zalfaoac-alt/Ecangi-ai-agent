package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.iaaa.deepmemory.FactStore.Fact
import org.ecangi.agent.iaaa.deepmemory.FactStore.Status
import org.ecangi.agent.iaaa.deepmemory.FactStore.Version
import java.util.UUID

/** Facts staged by a restore, written in batches; [saying] lets a repeated wording inside one backup be seen. */
internal class PendingFacts {
    val facts = LinkedHashMap<String, Fact>()
    private val wordings = HashMap<String, MutableSet<String>>()

    fun add(f: Fact) { facts[f.id] = f; wordings.getOrPut(FactStore.norm(f.text)) { LinkedHashSet() } += f.id }

    fun saying(words: String): List<Fact> = wordings[words].orEmpty().mapNotNull(facts::get).filter { FactStore.norm(it.text) == words }
}

/**
 * How a restored fact joins the memory of this phone. What he said himself outweighs what a model inferred, whichever
 * of
 * them is newer; the same words of two projects stay two facts; nothing he deleted comes back.
 */
internal object FactMerge {
    /** Two phones may differ by a day; a time further ahead is a wrong clock, not a newer edit. */
    private const val CLOCK_SKEW_MS = 24L * 60 * 60_000

    /**
     * Stages what changes; the number of facts that did. A record from a wrong clock would win every later merge and
     * undo what he says from now on (EAG-012): it never replaces a fact of this phone, and a new one is dated now.
     */
    fun merged(incoming: Fact, pending: PendingFacts, backend: FactBackend, now: Long): Int {
        val mine = pending.facts[incoming.id] ?: backend.byId(incoming.id)
        return when {
            mine == null -> joined(dated(incoming, now), pending, backend)
            ahead(incoming.updated, now) -> 0
            mine.erased && incoming.updated <= mine.updated -> 0   // deleted for good; an older copy does not bring it back
            else -> together(dated(incoming, now), mine, pending, backend)
        }
    }

    private fun ahead(time: Long, now: Long) = time - CLOCK_SKEW_MS > now

    private fun dated(f: Fact, now: Long): Fact {
        fun at(time: Long) = if (ahead(time, now)) now else time
        return f.copy(created = at(f.created), updated = at(f.updated),
            history = f.history.map { it.copy(at = at(it.at)) })
    }

    /** Two versions of one fact: the newer words, unless they were only inferred against his own. */
    private fun together(incoming: Fact, mine: Fact, pending: PendingFacts, backend: FactBackend): Int {
        val (newer, older) = if (incoming.updated > mine.updated) incoming to mine else mine to incoming
        val overruled = inferred(newer) && !newer.trashed && !older.erased && older.status == Status.CONFIRMED
        val base = if (overruled) older.copy(kind = newer.kind) else newer
        val other = if (overruled) newer else older
        val differs = !other.erased && !same(other.text, base.text)
        // An inferred alternative must never be presented as the owner's prior confirmed wording.
        // Retain it separately, even when a later confirmed correction has already superseded it.
        val separateGuess = differs && base.status == Status.CONFIRMED && inferred(other) && !other.trashed
        val history = (mine.history + incoming.history + listOfNotNull(Version(other.text, other.updated).takeIf { differs && !separateGuess }))
            .distinct().sortedBy { it.at }
        val merged = base.copy(history = history, sensitive = base.sensitive || other.sensitive && !base.erased)
        val doubt = if (separateGuess && !merged.trashed) beside(merged, other, pending, backend, superseded = !overruled) else null
        val settled = if (merged.status == Status.CONFIRMED && !merged.trashed && merged.updated > mine.updated)
            (backend.matching(FactIndex.DOUBTS, merged.id).filter { it.id !in pending.facts } + pending.facts.values)
                .filter { it.contradicts == merged.id && it.status == Status.CONTRADICTED && !it.trashed &&
                    ChatProject.sameScope(it.project, merged.project) && it.updated <= merged.updated }
                .map { it.copy(status = Status.SUPERSEDED, updated = merged.updated) }
        else emptyList()
        val changes = (listOfNotNull(merged.takeIf { it != mine }, doubt) + settled).onEach(pending::add)
        return if (changes.isEmpty()) 0 else 1
    }

    /** A fact this phone does not have under its id: new, a repetition, or his own word for what was only inferred here. */
    private fun joined(incoming: Fact, pending: PendingFacts, backend: FactBackend): Int {
        val alike = alike(incoming.text, pending, backend)
        val sure = incoming.status == Status.CONFIRMED && !incoming.trashed
        val here = alike.filter { ChatProject.sameScope(it.project, incoming.project) }
        // A deletion of one project must not suppress independent facts in another project.
        if (here.any { it.trashed }) return 0
        val settled = here.firstOrNull { it.status == Status.CONFIRMED }
        val raised = if (sure) raised(settled, here, incoming) else null
        // The same words said in general cover a project, except when only he confirmed them there.
        val known = settled != null || general(alike, sure) || !sure && here.isNotEmpty()
        val next = when {
            raised != null -> raised.copy(status = Status.CONFIRMED, source = incoming.source, origin = incoming.origin,
                updated = maxOf(raised.updated, incoming.updated), sensitive = raised.sensitive || incoming.sensitive,
                slot = raised.slot.ifEmpty { incoming.slot }, history = (raised.history + incoming.history).distinct().sortedBy { it.at })
            known -> null
            else -> incoming
        }
        next?.let(pending::add)
        return if (next == null) 0 else 1
    }

    /** The fact of this phone that his own confirmed word makes stronger, if any. */
    private fun raised(settled: Fact?, here: List<Fact>, incoming: Fact): Fact? =
        if (settled != null) settled.takeIf { it.origin.isNotEmpty() && incoming.origin.isEmpty() }
        else here.firstOrNull { it.status == Status.PROVISIONAL }

    /** The inferred wording waits beside his own, once, for him to decide. */
    private fun beside(fact: Fact, inferred: Fact, pending: PendingFacts, backend: FactBackend, superseded: Boolean): Fact? {
        val id = UUID.nameUUIDFromBytes((fact.id + "\n" + FactStore.norm(inferred.text)).toByteArray()).toString()
        val known = pending.facts[id] != null || backend.byId(id) != null || alike(inferred.text, pending, backend)
            .any { ChatProject.sameScope(it.project, fact.project) && (it.trashed || it.contradicts == fact.id) }
        return if (known) null else Fact(id, inferred.text, fact.kind, inferred.updated,
            if (superseded) fact.updated else inferred.updated, source = inferred.source,
            status = if (superseded) Status.SUPERSEDED else Status.CONTRADICTED, sensitive = inferred.sensitive,
            project = fact.project, contradicts = fact.id, slot = fact.slot, origin = inferred.origin)
    }

    private fun alike(text: String, pending: PendingFacts, backend: FactBackend): List<Fact> = FactStore.norm(text).let { words ->
        pending.saying(words) + backend.withNorm(words).filter { it.id !in pending.facts } }

    private fun inferred(f: Fact) = f.status == Status.PROVISIONAL || f.status == Status.CONTRADICTED
    private fun same(a: String, b: String) = FactStore.norm(a) == FactStore.norm(b)
}

/** The words are already said in general, outside every project. */
private fun general(alike: List<Fact>, sure: Boolean) =
    alike.any { !it.trashed && it.project.isEmpty() && (!sure || it.status == Status.CONFIRMED) }

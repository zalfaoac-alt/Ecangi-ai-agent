package org.ecangi.agent.iaaa.promises

import java.text.Normalizer
import java.util.Locale

/** What stands between the owner and each person, kept apart unless the source proves they are the same. */
internal object CommitmentPeople {
    data class Person(
        val name: String, val address: String, val owes: List<PromiseRecord>, val owed: List<PromiseRecord>,
        val finished: Int,
        /** Others with the same name: maybe the same person. Shown to the owner, never joined for him. */
        val maybeSame: List<String>
    )

    fun plainName(name: String): String =
        CommitmentReply.plain(Normalizer.normalize(name, Normalizer.Form.NFKC)).lowercase(Locale.ROOT)

    /** A mail address identifies a person. A bare name identifies one only inside the source that wrote it. */
    fun key(row: PromiseRecord): String =
        if (row.counterpartyAddress.isNotEmpty()) row.counterpartyAddress.lowercase(Locale.ROOT)
        else row.sourceAccount.orEmpty() + ":" + plainName(row.counterpartyName)

    fun all(rows: List<PromiseRecord>): List<Person> {
        val groups = rows.filter { CommitmentLifecycle.trackOf(it).stage != CommitmentStage.DISMISSED }.groupBy(::key)
        val names = groups.mapValues { (_, same) -> plainName(same.first().counterpartyName) }
        return groups.map { (key, same) ->
            val open = same.filter { it.status == PromiseStatus.OPEN }
            val alike = groups.filterKeys { it != key && names[it] == names[key] }.values.map { label(it.first()) }
            Person(same.first().counterpartyName, same.first().counterpartyAddress,
                open.filter { it.kind == PromiseKind.OWED_TO_OWNER },
                open.filter { it.kind == PromiseKind.OWED_BY_OWNER }, same.size - open.size, alike)
        }.sortedWith(compareByDescending<Person> { it.owes.size + it.owed.size }.thenBy { it.name })
    }

    fun label(row: PromiseRecord): String =
        if (row.counterpartyAddress.isEmpty()) row.counterpartyName
        else "${row.counterpartyName} <${row.counterpartyAddress}>"

    /** People whose name or address contains what the owner typed. */
    fun matching(rows: List<PromiseRecord>, words: String): List<Person> {
        val wanted = plainName(words)
        return if (wanted.isEmpty()) emptyList()
        else all(rows).filter { wanted in plainName(it.name) || wanted in it.address.lowercase(Locale.ROOT) }
    }
}

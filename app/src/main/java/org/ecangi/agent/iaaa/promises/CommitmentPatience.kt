package org.ecangi.agent.iaaa.promises

/** How often the same small question was put to the model, so an answer that never fits stops costing money. */
internal class CommitmentPatience(private val work: CommitmentWork) {
    fun used(about: String, id: String): Int = work.states.load().tries[key(about, id)]?.toIntOrNull() ?: 0

    fun use(about: String, id: String) {
        val key = key(about, id)
        work.save { it.copy(tries = it.tries - key + (key to ((it.tries[key]?.toIntOrNull() ?: 0) + 1).toString())) }
    }

    private fun key(about: String, id: String) = CommitmentReader.digest("$about/$id")

    companion object { const val MOST = 3 }
}

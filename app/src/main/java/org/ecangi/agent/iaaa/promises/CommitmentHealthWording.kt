package org.ecangi.agent.iaaa.promises

import org.ecangi.agent.R

/** Each thing the self-check can find, in the owner's own words. */
internal fun CommitmentWording.problem(value: CommitmentHealth.Problem): String = say(when (value) {
    CommitmentHealth.Problem.REGISTER_UNREADABLE -> R.string.commit_health_register
    CommitmentHealth.Problem.CHOICES_UNREADABLE -> R.string.commit_health_choices
    CommitmentHealth.Problem.SEARCH_FAILED -> R.string.commit_health_search
    CommitmentHealth.Problem.REMINDERS_FAILED -> R.string.commit_health_reminders
    CommitmentHealth.Problem.NOT_SHOWN -> R.string.commit_health_blocked
    CommitmentHealth.Problem.CLOSED_WRONGLY -> R.string.commit_health_careful
    CommitmentHealth.Problem.TEXT_SKIPPED -> R.string.commit_health_skipped
})

/** The last self-check in his words: when, what was put right alone and what still needs him. */
internal fun CommitmentWording.health(value: CommitmentHealth): List<String> = when {
    value.at == 0L -> listOf(say(R.string.commit_health_never))
    else -> listOfNotNull(
        say(if (value.problems.isEmpty()) R.string.commit_health_good else R.string.commit_health_found,
            CommitmentAnswers.time(value.at)),
        say(R.string.commit_health_repaired, value.repaired).takeIf { value.repaired > 0 }
    ) + value.problems.map { "⚠ " + problem(it) }
}

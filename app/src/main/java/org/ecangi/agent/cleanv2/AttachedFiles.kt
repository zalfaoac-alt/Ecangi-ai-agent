package org.ecangi.agent.cleanv2

import kotlinx.coroutines.CancellationException

/** Several files in one message: each is read by itself, and one that cannot be read never hides the others. */
internal object AttachedFiles {
    const val MAX = 10
    private const val TEXT_FOR_ALL = 72_000
    private const val SMALLEST_SHARE = 8_000

    /** The files already chosen and the new ones, each once, never more than [MAX]. */
    fun add(chosen: List<String>, new: List<String>): List<String> = (chosen + new).distinct().take(MAX)

    /**
     * What the model receives for [files]; [readOne] prepares a single file exactly as when it is sent alone. A
     * single file keeps its own error message; among several, the failure is told beside the name of its file.
     */
    suspend fun prompt(question: String, files: List<String>, readOne: suspend (String?) -> String): String {
        if (files.size < 2) return readOne(files.firstOrNull())
        val share = (TEXT_FOR_ALL / files.size).coerceAtLeast(SMALLEST_SHARE)
        val parts = files.mapIndexed { index, name ->
            val read = runCatching { readOne(name).removePrefix("User question: $question").trim() }
            val body = read.getOrElse { problem ->
                if (problem is CancellationException) throw problem
                "This file could not be read (${problem.javaClass.simpleName}). Say so by its name."
            }
            val cut = if (body.length > share) "\n(only the first part of this file is here: say so)" else ""
            "FILE ${index + 1} of ${files.size}: $name\n" + body.take(share) + cut
        }
        return "User question: $question\nThe owner attached ${files.size} files together. Use all of them; name the " +
            "file when it matters.\n\n" + parts.joinToString("\n\n")
    }
}

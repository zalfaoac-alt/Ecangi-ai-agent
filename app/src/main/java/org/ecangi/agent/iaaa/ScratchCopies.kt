package org.ecangi.agent.iaaa

import java.io.File

/**
 * Short-lived copies of his files, in one private folder that holds nothing else.
 *
 * Whoever makes a copy deletes it at the end. When Eagle is killed in between, nobody does; so the folder is emptied at
 * the next start, before anything can put a new copy there. Only this folder is touched, never a file of his.
 */
object ScratchCopies {
    private const val FOLDER = "eagle-scratch"

    /** Android sets this to the private cache folder of Eagle. */
    private fun temporary() = File(System.getProperty("java.io.tmpdir").orEmpty())

    fun folder(base: File = temporary()) = File(base, FOLDER)

    fun create(prefix: String, suffix: String, base: File = temporary()): File =
        File.createTempFile(prefix, suffix, folder(base).apply { mkdirs() })

    /** Only at the start of the process: a copy that is in use would be lost. */
    fun clear(base: File = temporary()) { folder(base).deleteRecursively() }
}

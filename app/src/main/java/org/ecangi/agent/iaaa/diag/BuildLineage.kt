package org.ecangi.agent.iaaa.diag

import android.content.Context
import org.ecangi.agent.BuildConfig

/**
 * R7.3: which commits this APK really contains. CI writes `eagle-lineage.txt` into the APK at build time: the Git ref
 * it was built from and the last 500 commit ids of its history (`git rev-list`). A fix is verified only on a build
 * from an approved line ([APPROVED_REFS]) whose history contains every build where the incident was seen — a higher
 * run number, a downgrade, a side branch or a local build (no lineage) can never verify anything.
 */
data class BuildLineage(val ref: String, val shas: Set<String>) {
    val trusted get() = ref in APPROVED_REFS

    /** This build descends from every build in [seenOn] ("name@sha#N") and is not one of them. */
    fun descendsFrom(current: String, seenOn: List<String>): Boolean {
        val mine = shaOf(current); val theirs = seenOn.map(::shaOf)
        return trusted && mine.isNotBlank() && mine in shas && theirs.isNotEmpty() && theirs.none { it.isBlank() || it == mine } &&
            theirs.all { it in shas }
    }

    companion object {
        /** The lines an approved build is made from; phase8/work is where the first ones came from. */
        val APPROVED_REFS = setOf("refs/heads/main", "refs/heads/eagle-final-premerge", "refs/heads/phase8/work")
        const val ASSET = "eagle-lineage.txt"

        // Audit identity requires the exact build-time commit, not a shortened ancestor or a UI label.
        private val FULL_COMMIT = Regex("[0-9a-f]{40}")
        internal val currentVersion: String get() = BuildConfig.VERSION_NAME
        internal val currentCommit: String? get() = fullCommit(BuildConfig.AUDIT_COMMIT)
        internal fun fullCommit(raw: String): String? = raw.takeIf(FULL_COMMIT::matches)

        fun shaOf(build: String) = build.substringAfter('@', "").substringBefore('#').trim().lowercase().takeIf { it.matches(Regex("[0-9a-f]{7,40}")) }?.take(12) ?: ""

        fun parse(text: String): BuildLineage? {
            val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
            val ref = lines.firstOrNull { it.startsWith("ref=") }?.removePrefix("ref=") ?: return null
            val shas = lines.filter { it.matches(Regex("[0-9a-f]{7,40}")) }.map { it.take(12) }.toSet()
            return if (shas.isEmpty()) null else BuildLineage(ref, shas)
        }

        /** null = unknown lineage (local build or asset missing): nothing is auto-verified. */
        fun load(c: Context): BuildLineage? = runCatching { c.assets.open(ASSET).bufferedReader().use { parse(it.readText()) } }.getOrNull()
    }
}

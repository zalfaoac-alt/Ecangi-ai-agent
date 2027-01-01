package org.ecangi.agent.iaaa

/** One leaf name, never a path. Preserve the exact Unicode spelling chosen by the owner. */
internal object SavedOutputName {
    private val pattern = Regex("[\\p{L}\\p{N}][\\p{L}\\p{M}\\p{N} ._-]{0,79}\\.(txt|pdf|md|csv|tsv|json|xml|yaml|yml|html|css|js|ts|py|kt|java|c|h|cpp|cs|go|rs|rb|php|swift|sql|sh|ini|toml|srt)")
    fun isValid(name: String): Boolean =
        pattern.matches(name) && ".." !in name && name.toByteArray(Charsets.UTF_8).size <= 255 &&
            name.substringBeforeLast('.').let { !it.endsWith(' ') && !it.endsWith('.') }
}

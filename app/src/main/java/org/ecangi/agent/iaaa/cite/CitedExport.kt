package org.ecangi.agent.iaaa.cite

/** "Copy with sources": URLs come only from the source ledger, never from model text. */
object CitedExport {
    fun build(result: CitedAnswerVerifier.Result, urlsBySourceId: Map<String, String>): String {
        val out = StringBuilder()
        out.append(if (result.mode == CitedAnswerVerifier.Mode.CHAT) "Type: general answer (no sources)\n"
            else "Type: research (${result.supportedCount} of ${result.factualCount} factual statements source-backed)\n")
        out.append('\n')
        result.segments.forEach { s ->
            val tag = when (s.status) {
                CitedAnswerVerifier.Status.SUPPORTED -> "[supported]"
                CitedAnswerVerifier.Status.DERIVED -> "[from cited sources above]"
                CitedAnswerVerifier.Status.INFERRED -> "[the answer's own conclusion]"
                CitedAnswerVerifier.Status.UNVERIFIED -> "[not verified: ${s.reason}]"
                CitedAnswerVerifier.Status.PLAIN -> ""
            }
            out.append(CitedAnswerVerifier.stripMarkers(s.text))
            if (s.markers.isNotEmpty()) out.append(' ').append(s.markers.joinToString("") { "[$it]" })
            if (tag.isNotEmpty()) out.append(' ').append(tag)
            out.append('\n')
        }
        // D2 (Batch 3): every accepted (source, quote) pair of a marker is listed, not only the first source's.
        val pairs = SourceGroups.pairs(result)
        if (pairs.isNotEmpty()) {
            out.append("\nSources:\n")
            pairs.forEach { (n, c) ->
                out.append("[$n] \"").append(c.quote).append("\"")
                urlsBySourceId[c.sourceId]?.let { out.append(" - ").append(it) }
                out.append('\n')
            }
        }
        if (result.rejected.isNotEmpty()) {
            out.append("\nRejected citations:\n")
            result.rejected.toSortedMap().forEach { (n, c) ->
                out.append("[$n] ").append(result.citationFailures[n] ?: "rejected")
                    .append(" | sourceId: ").append(c.sourceId?.ifBlank { null } ?: "(none)")
                    .append(" | quote: \"").append(c.quote.orEmpty()).append("\"\n")
            }
        }
        return out.toString().trimEnd()
    }
}

package org.ecangi.agent.cleanv2

import org.ecangi.agent.iaaa.RevisionRound
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier
import org.ecangi.agent.iaaa.cite.CopiedText
import org.ecangi.agent.iaaa.cite.SourceDisagreement

/** Everything a research answer is sent back for, in one request: one revision, not one per finding. */
internal object ReviewFindings {
    fun of(result: CitedAnswerVerifier.Result, records: List<ToolExecutionRecord>, pages: Map<String, String>): String? =
        listOfNotNull(
            RevisionRound.request(result),
            SourceDisagreement.request(SourceDisagreement.find(result, pages, SourceDisagreement.addresses(records))),
            CopiedText.request(CopiedText.find(result.plainText, pages))
        ).takeIf { it.isNotEmpty() }?.joinToString("\n\n")
}

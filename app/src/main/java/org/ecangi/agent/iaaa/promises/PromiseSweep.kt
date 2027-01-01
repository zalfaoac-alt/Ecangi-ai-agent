package org.ecangi.agent.iaaa.promises

/** Narrows one mailbox scan. The owner's own tap uses the defaults, which change nothing about it. */
internal class PromiseSweep(
    /** Extra Gmail search terms, such as a stretch of time. */
    val terms: String = "",
    /** The one linked account to read; null lets the connector use the only one there is. */
    val account: String? = null,
    /** True when this exact conversation was already read: the model is not asked about it again. */
    val known: (threadId: String, messageIds: Set<String>) -> Boolean = { _, _ -> false },
    /** Sees every conversation that was read completely, so later messages can be compared with open commitments. */
    val seen: (threadId: String, messages: List<PromiseExtraction.Message>) -> Unit = { _, _ -> }
)

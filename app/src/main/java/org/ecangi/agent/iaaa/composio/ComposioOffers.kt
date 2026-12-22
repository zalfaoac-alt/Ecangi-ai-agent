package org.ecangi.agent.iaaa.composio

import java.util.Locale

/** One eligibility rule for every road to an app tool: a valid public tool of an app the catalog offers. */
internal object ComposioOffers {
    fun offered(hit: ComposioClient.Hit, catalog: Map<String, ComposioClient.Toolkit>): ComposioClient.Toolkit? =
        catalog[key(hit.toolkit)]?.takeIf { it.enabled && isPublic(it.slug) && proper(hit) }

    fun proper(hit: ComposioClient.Hit): Boolean = ComposioClient.id(hit.slug) && isPublic(hit.slug)

    /** Search returns e.g. GMAIL while the session catalog reports gmail. */
    fun key(toolkit: String): String = toolkit.lowercase(Locale.ROOT)

    /** Official Composio session meta-tool namespace, not intent classification. */
    fun isPublic(value: String): Boolean = !value.startsWith("COMPOSIO_", ignoreCase = true)
}

package org.ecangi.agent.iaaa.composio

import java.util.Locale

/** One eligibility rule for every road to an app tool: a valid public tool of an app the catalog offers. */
internal object ComposioOffers {
    fun offered(hit: ComposioClient.Hit, catalog: Map<String, ComposioClient.Toolkit>): ComposioClient.Toolkit? =
        catalog[key(hit.toolkit)]?.takeIf { it.enabled && isPublic(it.slug) && proper(hit) }

    fun proper(hit: ComposioClient.Hit): Boolean =
        ComposioClient.id(hit.slug) && isPublic(hit.slug) && replacement(hit.slug) == null

    /** Composio's 2026-03-28 tool consolidation: rediscover schema, never silently reinterpret arguments. */
    fun replacement(slug: String): String? = when (slug) {
        "GOOGLEDRIVE_LIST_FILES" -> "GOOGLEDRIVE_FIND_FILE"
        "GOOGLEDRIVE_GET_FILE_V2" -> "GOOGLEDRIVE_GET_FILE_METADATA"
        else -> null
    }

    /** An unavailable label is not the name "null" and never an inferred email address. */
    fun accountLabel(raw: Any?, id: String): String = (raw as? String)
        ?.filterNot { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }
        ?.trim()?.take(80)?.takeIf { it.isNotBlank() && !it.equals("null", true) } ?: id

    /** Search returns e.g. GMAIL while the session catalog reports gmail. */
    fun key(toolkit: String): String = toolkit.lowercase(Locale.ROOT)

    /** Official Composio session meta-tool namespace, not intent classification. */
    fun isPublic(value: String): Boolean = !value.startsWith("COMPOSIO_", ignoreCase = true)
}

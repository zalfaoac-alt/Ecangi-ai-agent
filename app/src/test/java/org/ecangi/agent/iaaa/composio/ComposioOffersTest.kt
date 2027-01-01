package org.ecangi.agent.iaaa.composio

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ComposioOffersTest {
    private fun hit(slug: String, app: String) = ComposioClient.Hit(slug, app, "x", JSONObject(), true)
    private val catalog = listOf(ComposioClient.Toolkit("docs", true, false, true),
        ComposioClient.Toolkit("off", false, false, true)).associateBy { ComposioOffers.key(it.slug) }

    @Test fun onlyValidPublicToolsOfOfferedAppsPass() {
        assertNotNull(ComposioOffers.offered(hit("DOCS_FIND", "DOCS"), catalog))
        assertNull(ComposioOffers.offered(hit("OFF_FIND", "off"), catalog))
        assertNull(ComposioOffers.offered(hit("GONE_FIND", "gone"), catalog))
        assertNull(ComposioOffers.offered(hit("COMPOSIO_REMOTE_BASH_TOOL", "docs"), catalog))
        assertNull(ComposioOffers.offered(hit("not a slug", "docs"), catalog))
        assertEquals("gmail", ComposioOffers.key("GMAIL"))
    }

    @Test fun deprecatedDriveToolsAreNotOfferedAndMissingAliasIsNeverTheWordNull() {
        assertEquals("GOOGLEDRIVE_FIND_FILE", ComposioOffers.replacement("GOOGLEDRIVE_LIST_FILES"))
        assertEquals("GOOGLEDRIVE_GET_FILE_METADATA", ComposioOffers.replacement("GOOGLEDRIVE_GET_FILE_V2"))
        assertNull(ComposioOffers.replacement("GOOGLEDRIVE_FIND_FILE"))
        val drive = mapOf("googledrive" to ComposioClient.Toolkit("googledrive", true, false, true))
        assertNull(ComposioOffers.offered(hit("GOOGLEDRIVE_LIST_FILES", "googledrive"), drive))
        assertNotNull(ComposioOffers.offered(hit("GOOGLEDRIVE_FIND_FILE", "googledrive"), drive))
        for (missing in listOf(null, JSONObject.NULL, "null", "   ", JSONObject(), 1))
            assertEquals("ca_fixture", ComposioOffers.accountLabel(missing, "ca_fixture"))
        assertEquals("owner@example.invalid", ComposioOffers.accountLabel("owner@example.invalid", "ca_fixture"))
    }
}

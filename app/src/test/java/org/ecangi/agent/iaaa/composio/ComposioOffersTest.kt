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
}

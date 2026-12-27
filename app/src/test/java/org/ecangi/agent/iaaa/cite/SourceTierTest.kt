package org.ecangi.agent.iaaa.cite

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class SourceTierTest {
    @Test fun classifiesHosts() {
        assertEquals(SourceTier.OFFICIAL, SourceTier.of("https://www.bdl.gov.lb/rates"))
        assertEquals(SourceTier.OFFICIAL, SourceTier.of("https://data.worldbank.org/x"))
        assertEquals(SourceTier.OFFICIAL, SourceTier.of("https://www.cas.gov.lb/index.php"))
        assertEquals(SourceTier.NEWS, SourceTier.of("https://www.reuters.com/world/"))
        assertEquals(SourceTier.NEWS, SourceTier.of("https://www.nna-leb.gov.lb/ar/news"))
        assertEquals(SourceTier.REFERENCE, SourceTier.of("https://ar.wikipedia.org/wiki/x"))
        assertEquals(SourceTier.SOCIAL, SourceTier.of("https://www.reddit.com/r/lebanon"))
        assertEquals(SourceTier.OTHER, SourceTier.of("https://lirarate.org"))
    }

    @Test fun relevanceKeptSocialLast() {
        val hits = JSONArray().put(JSONObject().put("url", "https://reddit.com/a")).put(
            JSONObject().put("url", "https://lirarate.org"))
            .put(JSONObject().put("url", "https://imf.org/b"))
        val r = SourceTier.rank(hits)
        assertEquals("https://lirarate.org", r.getJSONObject(0).getString("url"))
        assertEquals("official", r.getJSONObject(1).getString("tier"))
        assertEquals("social_or_forum", r.getJSONObject(2).getString("tier"))
        assertEquals(SourceTier.OTHER, SourceTier.of("https://myhome.go.ro"))
    }
}

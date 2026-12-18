package org.ecangi.agent.iaaa.deepmemory

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FactCodecTest {
    @Test fun aFactSurvivesEncodeAndDecodeWithItsHistory() {
        val fact = FactStore.Fact("f1", "Lives in Beirut", FactStore.Kind.PROFILE, 1L, 5L,
            history = listOf(FactStore.Version("Lives in Jounieh", 2L)), source = "owner",
            status = FactStore.Status.CONFIRMED, slot = "residence")
        val back = FactCodec.decode(FactCodec.encode(fact), false)
        assertEquals(fact, back)
    }

    @Test fun aStatuslessLegacyRowIsConfirmedButAStatuslessNewRowIsOnlyProvisional() {
        val row = JSONObject().put("id", "f2").put("text", "x").put("kind", "FACT").put("created", 1).put("updated", 1)
        assertEquals(FactStore.Status.CONFIRMED, FactCodec.decode(row, true).status)
        assertEquals(FactStore.Status.PROVISIONAL, FactCodec.decode(row, false).status)
        assertTrue(FactStore.decode(row).text == "x")
    }
}

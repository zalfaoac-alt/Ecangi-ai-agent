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

    @Test fun preservesAllAuthoritativeFields() {
        val f = FactStore.Fact("id", "معلومة", FactStore.Kind.PROFILE, 1, 2,
            listOf(FactStore.Version("ancien", 1)), true, "owner", FactStore.Status.CONTRADICTED,
            true, "project", "other", "slot", "note:1")
        assertEquals(f, FactCodec.decode(FactCodec.encode(f), false))
    }

    @Test fun statuslessImportIsNotConfirmedButLegacyLocalFileIs() {
        val row = JSONObject().put("id", "id").put("text", "fact")
        assertEquals(FactStore.Status.PROVISIONAL, FactCodec.decode(row, false).status)
        assertEquals(FactStore.Status.CONFIRMED, FactCodec.decode(row, true).status)
        row.put("status", "unknown")
        assertEquals(FactStore.Status.PROVISIONAL, FactCodec.decode(row, true).status)
    }

    @Test fun aMalformedSensitivityFlagCannotTurnPrivateMemoryIntoOrdinaryMemory() {
        val f = FactStore.Fact("id", "synthetic private fixture", FactStore.Kind.PROFILE, 1, 2, sensitive = true)
        val malformed = listOf<Any>(org.json.JSONObject.NULL, 0, "unknown", org.json.JSONArray())
        val leaked = malformed.mapIndexedNotNull { i, value ->
            val json = FactCodec.encode(f).put("sensitive", value)
            i.takeIf { !FactCodec.decode(json, false).sensitive }
        }
        assertEquals(emptyList<Int>(), leaked)
        assertTrue(FactCodec.decode(FactCodec.encode(f), false).sensitive)
    }

}

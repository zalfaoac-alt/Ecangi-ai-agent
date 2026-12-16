package org.ecangi.agent.iaaa.deepmemory

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class FactCodecTest {
    @Test fun preservesAllAuthoritativeFields() {
        val f = FactStore.Fact("id", "معلومة", FactStore.Kind.PROFILE, 1, 2,
            listOf(FactStore.Version("ancien", 1)), true, "owner", FactStore.Status.CONTRADICTED,
            true, "project", "other", "slot", "note:1")
        assertEquals(f, FactCodec.decode(FactCodec.encode(f)))
    }
    @Test fun statuslessImportIsNotConfirmedButLegacyLocalFileIs() {
        val row = JSONObject().put("id", "id").put("text", "fact")
        assertEquals(FactStore.Status.PROVISIONAL, FactCodec.decode(row).status)
        assertEquals(FactStore.Status.CONFIRMED, FactCodec.decode(row, true).status)
        row.put("status", "unknown")
        assertEquals(FactStore.Status.PROVISIONAL, FactCodec.decode(row, true).status)
    }
}

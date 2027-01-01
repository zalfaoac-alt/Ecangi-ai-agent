package org.ecangi.agent.iaaa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UsageResponseCodecTest {
    @Test fun onlyNonnegativeConsistentTokenCountsAreAcceptedFromTheResponse() {
        assertEquals(UsageLedger.Day(1, 10, 3, 4), UsageResponseCodec.parseUsage(
            """{"usage":{"prompt_tokens":10,"prompt_cache_hit_tokens":3,"completion_tokens":4}}"""))
        assertNull(UsageResponseCodec.parseUsage(
            """{"usage":{"prompt_tokens":2,"prompt_cache_hit_tokens":3,"completion_tokens":4}}"""))
        assertNull(UsageResponseCodec.parseUsage("""{"usage":{"prompt_tokens":-1,"completion_tokens":4}}"""))
        assertNull(UsageResponseCodec.parseUsage("""{"usage":{"prompt_tokens":"10","completion_tokens":4}}"""))
    }
}

package org.ecangi.agent.iaaa.provider

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DynamicProviderHealthTest {
    @Test fun failuresSuspendAndAfterCooldownAnEligibleProviderCanReturn() {
        val first = DynamicProviderHealth().failed(1000, daily = false)
        assertFalse(first.available(1000))
        assertTrue(first.blockedUntilMillis > 1000)
        assertTrue(first.available(first.blockedUntilMillis))
        val second = first.failed(first.blockedUntilMillis, daily = false)
        assertTrue(second.blockedUntilMillis - first.blockedUntilMillis > first.blockedUntilMillis - 1000)
        val recovered = second.succeeded(30)
        assertEquals(0, recovered.failures)
        assertTrue(recovered.available(1000))
        assertEquals(30L, recovered.estimateMillis)
    }

    @Test fun rankingUsesObservedLatencyAndFailureAndDailyQuotaCooldown() {
        val fast = DynamicProviderHealth().succeeded(200)
        val slow = DynamicProviderHealth().succeeded(3000)
        assertTrue(fast.score < slow.score)
        val quota = fast.failed(1_000, daily = true)
        assertFalse(quota.available(1001))
        assertTrue(quota.blockedUntilMillis > 60_000)
        assertEquals(quota, DynamicProviderHealth.decode(quota.encode()))
    }

    @Test fun newerPositiveQuotaProofUnblocksDailyFailureButNotPermanentOrStale() {
        val daily = DynamicProviderHealth().failed(1000, daily = true)
        val renewed = daily.quota(FreeQuotaEvidence.Counter(50, 50), 1001)
        assertTrue(renewed.available(1001))
        assertFalse(daily.quota(FreeQuotaEvidence.Counter(50, 50), 999).available(1001))
        assertFalse(daily.quota(FreeQuotaEvidence.Counter(50, 0), 1001).available(1001))
        val permanent = DynamicProviderHealth().failed(1000, daily = false, permanent = true)
        assertFalse(permanent.quota(FreeQuotaEvidence.Counter(50, 50), 1001).available(1001))
    }

    @Test fun registryRestoresConfigurationWithoutKeysOrActivationAndNeverOverwrites() {
        val registry = DynamicProviderRegistry(object : DynamicProviderRegistry.Records {
            private var data = ""
            override fun read() = data
            override fun write(value: String) { data = value }
        })
        val m = checkNotNull(BackupModel.of("Unknown", "https://new.example/v1", "model", "1", "2"))
        val p = registry.add(m, "long-secret-token", true)
        registry.qualify(p, ModelExam.Result.PASSED, true)
        val snapshot = registry.exportSettings()
        assertFalse(snapshot.toString().contains("long-secret-token"))
        val recovered = DynamicProviderRegistry.parseSettings(snapshot).single()
        assertEquals(p.id, recovered.id)
        assertEquals(m.baseUrl, recovered.model.baseUrl)
        assertFalse(recovered.enabled)
        assertFalse(recovered.paid)
        assertFalse(recovered.eligible)
        assertEquals("", recovered.credential)
        registry.restoreSettings(snapshot)
        assertTrue(registry.get(p.id)!!.eligible)
    }

    @Test fun quotaStateCrossProductCannotClearAPermanentOrUnprovenHold() {
        val start = 1000L
        val states = listOf(false, true).flatMap { daily -> listOf(false, true).map {
            permanent -> daily to permanent } }
        val evidence = listOf(start - 1, start, start + 1).flatMap {
            time -> listOf(-1, 0, 1, 10, 11).map { time to it } }
        var checked = 0
        for ((daily, permanent) in states) for ((time, remaining) in evidence) {
            val blocked = DynamicProviderHealth().failed(start, daily, permanent)
            val next = blocked.quota(FreeQuotaEvidence.Counter(10, remaining), time)
            val authorizedRenewal = daily && !permanent && time > start && remaining in 1..10
            assertEquals("$daily/$permanent/$time/$remaining", authorizedRenewal, next.available(start + 1))
            assertEquals(next, DynamicProviderHealth.decode(next.encode()))
            checked++
        }
        assertEquals(60, checked)
    }

}

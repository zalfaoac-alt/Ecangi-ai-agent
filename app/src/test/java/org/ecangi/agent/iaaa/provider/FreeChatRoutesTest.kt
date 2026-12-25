package org.ecangi.agent.iaaa.provider

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FreeChatRoutesTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var world: ProviderWorld

    @Before fun start() { world = ProviderWorld(folder.root) }
    @After fun stop() = world.close()

    /** What each choice does is in ProviderModeTest; here only who leads. */
    @Test fun onlyAutoLetsFreeServicesFollowThePaidPrimary() {
        val policy = FreeProviderPolicy(world.phone)
        for (mode in ProviderMode.choices) {
            policy.choose(mode)
            assertEquals(mode == ProviderMode.AUTO, FreeChatRoutes.paidFirst(world.phone) != null)
        }
    }
}

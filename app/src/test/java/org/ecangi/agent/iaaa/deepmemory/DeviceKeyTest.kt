package org.ecangi.agent.iaaa.deepmemory

import org.junit.After
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import javax.crypto.KeyGenerator

class DeviceKeyTest {
    @After fun clear() { DeviceKey.override = null }

    @Test fun offAPhoneThereIsNoKeystoreKey() { assertNull(DeviceKey.get()) }

    @Test fun testsCanSupplyAKey() {
        val k = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        DeviceKey.override = { k }
        assertSame(k, DeviceKey.get())
    }
}

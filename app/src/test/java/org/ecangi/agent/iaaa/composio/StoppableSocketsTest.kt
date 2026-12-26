package org.ecangi.agent.iaaa.composio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

class StoppableSocketsTest {
    @Test fun theSocketIsThePhonesOwnEncryptedOneAndStopClosesIt() {
        val calls = ComposioDiscovery { true }
        val socket = ComposioCalls.within(calls) { StoppableSockets().createSocket() }
        assertTrue(socket is SSLSocket)
        assertFalse(socket.isClosed)
        calls.cancel()
        assertTrue(socket.isClosed)
    }

    @Test fun theCiphersAreUnchanged() {
        val own = SSLSocketFactory.getDefault() as SSLSocketFactory
        assertArrayEquals(own.defaultCipherSuites, StoppableSockets().defaultCipherSuites)
        assertArrayEquals(own.supportedCipherSuites, StoppableSockets().supportedCipherSuites)
    }
}

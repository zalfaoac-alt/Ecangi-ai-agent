package org.ecangi.agent.iaaa.diag

import java.net.SocketException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkDropTest {
    @Test fun firebaseSocketDropIsBenign() =
        assertTrue(NetworkDrop.benign("Firebase Blocking Thread #1", SocketException("Software caused connection abort")))
    @Test fun wrappedDropIsBenign() =
        assertTrue(NetworkDrop.benign("Firebase Blocking Thread #2", RuntimeException("x", SocketException("y"))))
    @Test fun appThreadErrorsStillCrash() =
        assertFalse(NetworkDrop.benign("main", SocketException("z")))
    @Test fun nonNetworkErrorsStillCrash() =
        assertFalse(NetworkDrop.benign("Firebase Blocking Thread #1", IllegalStateException("bug")))
}

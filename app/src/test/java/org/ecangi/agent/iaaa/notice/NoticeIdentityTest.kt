package org.ecangi.agent.iaaa.notice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NoticeIdentityTest {
    @Test fun exactIdentitySeparatesHashCollisionsWithoutExposingTheKey() {
        val a = "task:Aa"; val b = "task:BB"
        val id = a.hashCode() and Int.MAX_VALUE
        assertEquals(id, b.hashCode() and Int.MAX_VALUE)
        val first = NoticeIdentity.of(a, id)
        val second = NoticeIdentity.of(b, id)
        assertNotEquals(first, second)
        assertEquals(first, NoticeIdentity.of(a, id))
        assertNotEquals(first, NoticeIdentity.of(a, id + 1))
        assertTrue(NoticeIdentity.owned(first.tag))
        assertFalse(NoticeIdentity.owned(null))
        assertFalse(NoticeIdentity.owned("not-eagle"))
        assertFalse(first.tag.contains(a))
    }
}

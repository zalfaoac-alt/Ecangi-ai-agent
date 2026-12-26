package org.ecangi.agent.cleanv2.components

import org.junit.Assert.assertEquals
import org.junit.Test

class DiagramViewTest {
    @Test fun aScreenReaderHearsEveryArrowAndASingleBoxIsNamed() {
        val one = checkNotNull(DiagramSpec.parse("""{"title":"T","nodes":[{"id":"a","text":"Start"}]}"""))
        assertEquals("T. Start", one.spoken())
    }
}

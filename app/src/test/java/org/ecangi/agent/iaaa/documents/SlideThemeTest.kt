package org.ecangi.agent.iaaa.documents

import org.junit.Assert.assertEquals
import org.junit.Test
import javax.xml.parsers.DocumentBuilderFactory

class SlideThemeTest {
    /** PowerPoint repairs or refuses a file whose theme misses one of its twelve colours or three styles. */
    @Test fun theThemeIsCompleteXml() {
        val root = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(SlideTheme.xml().byteInputStream()).documentElement
        assertEquals(12, root.getElementsByTagName("a:srgbClr").length)
        assertEquals(3, root.getElementsByTagName("a:effectStyle").length)
        assertEquals(3, root.getElementsByTagName("a:ln").length)
    }
}

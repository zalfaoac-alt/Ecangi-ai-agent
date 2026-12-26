package org.ecangi.agent.cleanv2.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagramSpecTest {
    private val steps = """{"title":"طلب إجازة","nodes":[{"id":"a","text":"تقديم الطلب"},
        {"id":"b","text":"موافقة؟","type":"decision"},{"id":"c","text":"تسجيل"},{"id":"d","text":"رفض"}],
        "edges":[{"from":"a","to":"b"},{"from":"b","to":"c","text":"نعم"},
        {"from":"b","to":"d","text":"لا"},{"from":"d","to":"a","text":"تعديل"}]}"""

    @Test fun aWorkflowBecomesRowsAndALoopDoesNotPushItsStartDown() {
        val spec = checkNotNull(DiagramSpec.parse(steps))
        assertEquals(listOf(0, 1, 2, 2), spec.rows())
        assertTrue(spec.nodes[1].decision)
        assertEquals("موافقة؟ (نعم) → تسجيل", spec.links()[1])
        assertTrue(spec.spoken().startsWith("طلب إجازة. تقديم الطلب → موافقة؟"))
    }

    @Test fun theCommonMermaidFlowchartIsDrawnToo() {
        val spec = checkNotNull(DiagramSpec.mermaid(
            "graph TD;\nA[Phone] -->|HTTPS| B(Server)\nB --> C{Paid?}\nC -- yes --> D[(Store)]\nC --> A"))
        assertEquals(listOf("Phone", "Server", "Paid?", "Store"), spec.nodes.map { it.text })
        assertEquals(listOf("HTTPS", "", "yes", ""), spec.edges.map { it.text })
        assertEquals(listOf(0, 1, 2, 3), spec.rows())
        assertTrue(spec.nodes[2].decision)
        assertEquals(2, checkNotNull(DiagramSpec.mermaid("flowchart LR\nA --> B --> C")).edges.size)
    }

    @Test fun anythingUnclearStaysCode() {
        listOf("", "not json", """{"nodes":[]}""", """{"nodes":[{"id":"a","text":" "}]}""",
            """{"nodes":[{"id":"a","text":"x"},{"id":"a","text":"y"}]}""",
            """{"nodes":[{"id":"a","text":"x"}],"edges":[{"from":"a","to":"z"}]}""")
            .forEach { assertNull(it, DiagramSpec.parse(it)) }
        val many = (1..DiagramSpec.MAX_NODES + 1).joinToString(",") { """{"id":"$it","text":"$it"}""" }
        assertNull(DiagramSpec.parse("""{"nodes":[$many]}"""))
        listOf("sequenceDiagram\nA->>B: hi", "graph TD\nA -->", "graph TD\nsubgraph x\nA-->B\nend", "graph TD")
            .forEach { assertNull(it, DiagramSpec.mermaid(it)) }
    }
}

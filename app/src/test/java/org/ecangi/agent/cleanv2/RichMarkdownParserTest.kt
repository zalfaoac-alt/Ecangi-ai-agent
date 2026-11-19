package org.ecangi.agent.cleanv2

import org.junit.Assert.*
import org.junit.Test

class RichMarkdownParserTest {
    @Test fun headingsListsLinksAndTablesRemainSeparateBlocks() {
        val raw = """# الخلاصة

**النتيجة:** [مصدر رسمي](https://example.org)

| العنصر | الحالة |
|---|---|
| Gemini | متاح |

- اختبار

```kotlin
val a = 1
```"""
        val blocks = RichMarkdownParser.parse(raw)
        assertTrue(blocks.any { it.kind == "title" && it.content == "الخلاصة" })
        assertTrue(blocks.any { it.kind == "table" && it.cells.size == 2 })
        assertTrue(blocks.any { it.kind == "bullet" })
        assertTrue(blocks.any { it.kind == "code" && it.content.contains("val a") })
        assertTrue(blocks.any { it.kind == "paragraph" && it.content.contains("https://example.org") })
    }
    @Test fun longInputIsBounded() {
        val blocks = RichMarkdownParser.parse("line\n\n".repeat(2000))
        assertTrue(blocks.size <= 300)
    }
}

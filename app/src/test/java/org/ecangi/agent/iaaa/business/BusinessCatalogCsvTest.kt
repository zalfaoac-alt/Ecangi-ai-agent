package org.ecangi.agent.iaaa.business

import java.nio.charset.CharacterCodingException
import org.junit.Assert.*
import org.junit.Test

class BusinessCatalogCsvTest {
    private val header = "entry_id,kind,name,description,variant_id,variant_title,minor_units,currency,stock"
    private val valid = "a,PRODUCT,Tomato,,single,One,125,USD,4"
    private fun parse(vararg rows: String) = BusinessCatalogCsv.parse(
        (listOf(header) + rows).joinToString("\n").toByteArray(Charsets.UTF_8)
    )

    @Test fun utf8BomQuotedCommasEscapedQuotesAndMultilineCrLf() {
        val text = "\uFEFF$header\r\np,SERVICE,\"أهلاً, été\",\"Line 1\r\nLine \"\"2\"\"\",v,Standard,100,EUR,\r\n"
        val entry = BusinessCatalogCsv.parse(text.toByteArray()).single()
        assertEquals("أهلاً, été", entry.name)
        assertEquals("Line 1\nLine \"2\"", entry.description)
        assertEquals(100L, entry.variants.single().minorUnits)
        assertNull(entry.variants.single().stock)
    }

    @Test fun groupsVariantsAndPreservesInputOrderWithoutPolicyMutation() {
        val entries = parse(valid, "a,PRODUCT,Tomato,,bulk,Box,1250,USD,10", "b,SERVICE,Install,,std,Standard,0,EUR,")
        assertEquals(listOf("a", "b"), entries.map { it.id })
        assertEquals(listOf("single", "bulk"), entries.first().variants.map { it.id })
        assertNull(entries.first().description)
        assertEquals(0L, entries.last().variants.single().minorUnits)
    }

    @Test fun refusesTheWholeBatchWhenAnyLaterRowIsInvalid() {
        listOf(valid, "a,PRODUCT,Other,,bulk,Box,1,USD,", "a,SERVICE,Tomato,,bulk,Box,1,USD,",
            "a,PRODUCT,Tomato,Changed,bulk,Box,1,USD,", "b,SERVICE,Demo,,std,Standard,1,FAKE,",
            "b,SERVICE,Demo,,std,Standard,1,XXX,", "b,SERVICE,Demo,,std,Standard,1,USD,-1",
            "b,SERVICE,Demo,,std,Standard,1.2,USD,", "b,SERVICE,Demo,,std,Standard,1,USD,2147483648",
            "b,SERVICE,Demo,,std,Standard,9223372036854775808,USD,", "b,SERVICE,Demo,,std,Standard,01,USD,").forEach { bad ->
            val e = assertThrows(IllegalArgumentException::class.java) { parse(valid, bad) }
            assertEquals("Invalid catalog record 2", e.message)
        }
    }

    @Test fun rejectsMalformedCsvBadUtf8AndUnexpectedColumns() {
        listOf("$header\n$valid,extra", "$header\n$aBrokenRow", "$header\n$valid\rX",
            "$header\n$valid\n\n", "$header\n\"a\"extra,1", "$header\n\"unfinished",
            "$header\n$valid\u0000", "$header\n", "Wrong header\n$valid").forEach { bad ->
            assertThrows(IllegalArgumentException::class.java) { BusinessCatalogCsv.parse(bad.toByteArray()) }
        }
        assertThrows(CharacterCodingException::class.java) {
            BusinessCatalogCsv.parse(byteArrayOf(0xC0.toByte(), 0xAF.toByte()))
        }
    }

    @Test fun refusesOversizeInputTooManyRowsEntriesOrVariantsAndOversizeField() {
        assertThrows(IllegalArgumentException::class.java) {
            BusinessCatalogCsv.parse(ByteArray(BusinessCatalogCsv.MAX_BYTES + 1))
        }
        assertThrows(IllegalArgumentException::class.java) { parse(*Array(2_001) { valid }) }
        assertThrows(IllegalArgumentException::class.java) {
            parse(*Array(501) { "a$it,SERVICE,Item,,v,Standard,1,USD," })
        }
        assertThrows(IllegalArgumentException::class.java) {
            parse(*Array(33) { "a,SERVICE,Item,,v$it,Standard,1,USD," })
        }
        assertThrows(IllegalArgumentException::class.java) {
            parse("a,PRODUCT,Demo,${"x".repeat(2501)},v,Std,1,USD,")
        }
    }

    private companion object { const val aBrokenRow = "a,PRODUCT,Tomato" }
}

package org.ecangi.agent.iaaa.business

import org.junit.Assert.*
import org.junit.Test

internal fun fixtureCatalog(name: String) = BusinessCatalog(
    listOf(CatalogEntry("same-item", CatalogKind.PRODUCT, name, null,
        listOf(CatalogVariant("one", "Synthetic variant", 120, "USD", 10)))),
    mapOf(BusinessPolicyKind.DELIVERY to "Synthetic policy")
)

class BusinessCatalogTest {
    @Test fun validatesStockCurrencyAndIdsWithoutFloatingPointPrices() {
        val fixture = fixtureCatalog("Synthetic")
        val entry = fixture.entries.single()
        val variant = entry.variants.single()
        assertEquals(120L, variant.minorUnits)
        assertThrows(IllegalArgumentException::class.java) { variant.copy(currency = "XXX") }
        assertThrows(IllegalArgumentException::class.java) { variant.copy(minorUnits = -1) }
        assertThrows(IllegalArgumentException::class.java) { variant.copy(stock = -1) }
        assertThrows(IllegalArgumentException::class.java) { entry.copy(variants = listOf(variant, variant)) }
        assertThrows(IllegalArgumentException::class.java) { fixture.copy(entries = listOf(entry, entry)) }
    }
}

package org.ecangi.agent.iaaa.business

internal enum class CatalogKind { PRODUCT, SERVICE }
internal enum class BusinessPolicyKind { DELIVERY, REFUND, PAYMENT, WARRANTY, BOOKING }

internal data class CatalogVariant(
    val id: String, val title: String, val minorUnits: Long, val currency: String, val stock: Int?
) {
    init {
        requireBusinessId(id); requireText(title, 160); require(minorUnits >= 0)
        requireCurrency(currency); require(stock == null || stock >= 0)
    }
}

internal data class CatalogEntry(
    val id: String, val kind: CatalogKind, val name: String, val description: String?, val variants: List<CatalogVariant>
) {
    init {
        requireBusinessId(id); requireText(name, 160); requireOptionalText(description, 2500)
        require(variants.size in 1..32 && variants.map { it.id }.toSet().size == variants.size)
    }
}

internal data class BusinessCatalog(val entries: List<CatalogEntry>, val policies: Map<BusinessPolicyKind, String>) {
    init {
        require(entries.size <= 500 && entries.map { it.id }.toSet().size == entries.size)
        policies.values.forEach { requireText(it, 4000) }
    }
}

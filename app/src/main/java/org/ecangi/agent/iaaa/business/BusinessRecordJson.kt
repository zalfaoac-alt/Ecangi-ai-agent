package org.ecangi.agent.iaaa.business

import org.json.JSONArray
import org.json.JSONObject

/** On-disk schema. The catalog tenant marker is authenticated by the enclosing ciphertext. */
internal object BusinessRecordJson {
    data class Registry(val profiles: Map<String, BusinessProfile>, val channels: List<BusinessChannel>) {
        init {
            require(channels.all { it.businessId in profiles })
            require(channels.map { it.phoneNumberId }.toSet().size == channels.size)
            require(channels.map { it.displayNumber }.toSet().size == channels.size)
        }
    }

    private const val VERSION = 1
    private fun array(items: Iterable<JSONObject>) = JSONArray().also { out -> items.forEach { out.put(it) } }
    private fun JSONArray.rows() = (0 until length()).map(::getJSONObject)
    private fun JSONObject.optionalText(key: String) = if (isNull(key)) null else get(key) as String
    private fun JSONObject.exactInt(key: String) = get(key) as Int
    private fun JSONObject.exactLong(key: String) = when (val value = get(key)) {
        is Int -> value.toLong()
        is Long -> value
        else -> throw IllegalArgumentException("Invalid integer")
    }
    private fun JSONObject.validate(kind: String) {
        require(get("kind") == kind && exactInt("version") == VERSION) { "Invalid business record" }
    }

    fun registryToStorage(record: Registry): JSONObject = JSONObject().put("kind", "registry").put("version", VERSION)
        .put("profiles", array(record.profiles.values.map { p ->
            JSONObject().put("id", p.id).put("display", p.displayName).put("legal", p.legalName ?: JSONObject.NULL)
                .put("type", p.type).put("locale", p.locale.name).put("timezone", p.timezone)
                .put("currency", p.currency).put("status", p.status.name)
                .put("hours", array(p.hours.map { h ->
                    JSONObject().put("day", h.day).put("start", h.startMinute).put("end", h.endMinute)
                }))
        }))
        .put("channels", array(record.channels.map { c ->
            JSONObject().put("business", c.businessId).put("meta", c.metaAccountId).put("waba", c.wabaId)
                .put("phoneId", c.phoneNumberId).put("number", c.displayNumber)
                .put("display", c.displayName).put("verification", c.verification.name)
        }))

    fun registryFromStorage(input: JSONObject): Registry {
        input.validate("registry")
        val profiles = input.getJSONArray("profiles").rows().map { p ->
            BusinessProfile(p.get("id") as String, p.get("display") as String, p.optionalText("legal"), p.get("type") as String,
                CustomerLocale.valueOf(p.get("locale") as String), p.get("timezone") as String, p.get("currency") as String,
                BusinessStatus.valueOf(p.get("status") as String), p.getJSONArray("hours").rows().map { h ->
                    OpeningHours(h.exactInt("day"), h.exactInt("start"), h.exactInt("end"))
                })
        }
        val indexed = profiles.associateBy(BusinessProfile::id)
        require(indexed.size == profiles.size)
        return Registry(indexed, input.getJSONArray("channels").rows().map { c ->
            BusinessChannel(c.get("business") as String, c.get("meta") as String, c.get("waba") as String,
                c.get("phoneId") as String, c.get("number") as String, c.get("display") as String,
                NumberVerification.valueOf(c.get("verification") as String))
        })
    }

    fun catalogToStorage(record: BusinessCatalog, businessId: String): JSONObject =
        JSONObject().put("kind", "catalog").put("version", VERSION).put("business", businessId)
            .put("entries", array(record.entries.map { entry ->
                JSONObject().put("id", entry.id).put("kind", entry.kind.name).put("name", entry.name)
                    .put("description", entry.description ?: JSONObject.NULL)
                    .put("variants", array(entry.variants.map { v ->
                        JSONObject().put("id", v.id).put("title", v.title).put("minor", v.minorUnits)
                            .put("currency", v.currency).put("stock", v.stock ?: JSONObject.NULL)
                    }))
            }))
            .put("policies", JSONObject().apply { record.policies.forEach { (key, value) -> put(key.name, value) } })

    fun catalogFromStorage(input: JSONObject, businessId: String): BusinessCatalog {
        input.validate("catalog")
        require(input.get("business") == businessId) { "Catalog belongs to a different business" }
        val policies = input.getJSONObject("policies")
        val contents = input.getJSONArray("entries").rows().map { entry ->
            CatalogEntry(entry.get("id") as String, CatalogKind.valueOf(entry.get("kind") as String),
                entry.get("name") as String, entry.optionalText("description"),
                entry.getJSONArray("variants").rows().map { v ->
                    CatalogVariant(v.get("id") as String, v.get("title") as String, v.exactLong("minor"),
                        v.get("currency") as String, if (v.isNull("stock")) null else v.exactInt("stock"))
                })
        }
        return BusinessCatalog(contents, policies.keys().asSequence().associate {
            BusinessPolicyKind.valueOf(it) to (policies.get(it) as String)
        })
    }
}

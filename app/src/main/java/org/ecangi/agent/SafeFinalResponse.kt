package org.ecangi.agent

/** Compatibility facade: all response validation is centralized. */
object SafeFinalResponse {
    fun normalize(raw: String): String? = CentralResponseParser.parse(raw)
}

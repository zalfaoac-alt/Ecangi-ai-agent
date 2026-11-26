package org.ecangi.agent.cleanv2.components

/** Settings show whether each key is stored, never the key itself. */
object KeyStatusText {
    fun line(provider: String, present: Boolean): String =
        "$provider key: " + if (present) "saved" else "missing"
}

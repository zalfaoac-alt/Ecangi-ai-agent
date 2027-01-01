package org.ecangi.agent.iaaa.notice

import java.security.MessageDigest

/** Android's notification identity is (tag, id), never the potentially colliding integer alone. */
internal data class NoticeIdentity(val tag: String, val id: Int) {
    companion object {
        private const val PREFIX = "eagle.notice."
        fun tag(key: String): String = PREFIX +
            MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
        fun of(key: String, id: Int) = NoticeIdentity(tag(key), id)
        fun owned(tag: String?): Boolean = tag?.startsWith(PREFIX) == true
    }
}

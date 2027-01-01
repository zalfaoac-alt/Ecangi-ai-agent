package org.ecangi.agent.iaaa.mcp

import org.ecangi.agent.cleanv2.tr

/** What the owner's approval card shows about the exact server and tool a call would reach (read at card time). */
internal object McpCardFacts {
    /** [verdict] = why Eagle asks and what it may cost; [claims] = what the server says about itself. */
    class Facts(
        val serverName: String, val url: String, val origin: String, val verdict: String, val claims: String
    )

    /** Installed by the module; null in pure JVM tests, where the card says the server is not known. */
    @Volatile var lookup: (serverId: String, tool: String) -> Facts? = { _, _ -> null }

    fun lines(serverId: String, tool: String): String {
        val f = lookup(serverId, tool)
            ?: return tr("الخادم %s ليس في قائمة إيجل.", serverId) + "\n" + tr("الأداة: %s", tool) + "\n"
        return listOf(tr("الخادم: %s", f.serverName), tr("عنوانه: %s", f.url), f.origin, tr("الأداة: %s", tool),
            f.verdict, f.claims, "").joinToString("\n")
    }

    fun origin(source: McpSource): String = when (source) {
        McpSource.OWNER -> tr("أنت أضفت هذا العنوان.")
        McpSource.CATALOG -> tr("العنوان من قائمة إيجل.")
        McpSource.REGISTRY -> tr("العنوان من السجل العام للخوادم.")
        McpSource.MODEL -> tr("العنوان اقترحه النموذج.")
    }

    fun verdict(reasons: List<String>, cost: McpCost): String =
        (listOf(price(cost)) + reasons.map(::why)).joinToString("\n")

    fun claims(readOnly: Boolean?): String = when (readOnly) {
        true -> tr("يقول الخادم إنها تقرأ فقط ولا تغيّر شيئاً.")
        false -> tr("يقول الخادم إنها قد تغيّر شيئاً.")
        null -> tr("لا يقول الخادم إن كانت تغيّر شيئاً.")
    }

    private fun price(cost: McpCost): String = when (cost) {
        McpCost.FREE -> tr("استعمالها مجاني.")
        McpCost.UNKNOWN -> tr("كلفتها غير معروفة.")
        McpCost.PAID -> tr("قد تكلّفك مالاً.")
        McpCost.CARD_REQUIRED -> tr("يطلب الخادم بطاقة دفع.")
    }

    /** Each reason of [McpTrust]; one that has no words yet is still said, in general. */
    internal fun why(reason: String): String = when (reason) {
        "NOT_VERIFIED_READ_ONLY" -> tr("لم يثبت أنها تقرأ فقط.")
        "FINANCIAL_WRITE" -> tr("قد تحرّك مالك. لا رجعة عن هذا بعد التنفيذ.")
        "DECLARED_DESTRUCTIVE" -> tr("يقول الخادم إنها قد تحذف أو تغيّر ما لا يُستعاد.")
        "FINANCIAL_READ" -> tr("تقرأ معلومات مالية.")
        "COST_NOT_FREE" -> tr("لم تؤكّد أنت أن الخادم مجاني.")
        "NO_KNOWN_ANSWER_TEST" -> tr("لم تنجح بعد في اختبار جوابه معروف.")
        "CONTRACT_CHANGED" -> tr("تغيّرت الأداة منذ آخر اختبار.")
        "TEST_EXPIRED" -> tr("مضى على آخر اختبار أكثر من أسبوع.")
        "TEST_TIME_IN_FUTURE" -> tr("تاريخ آخر اختبار غير صحيح.")
        "LAST_CHECK_FAILED" -> tr("فشل آخر فحص للخادم.")
        "OWNER_DID_NOT_ALLOW_AUTO_READ" -> tr("لم تسمح للخادم بالقراءة من دون سؤالك.")
        "UNKNOWN_PUBLISHER" -> tr("صاحب الخادم غير معروف لإيجل.")
        else -> tr("تحتاج إلى موافقتك في كل مرة.")
    }
}

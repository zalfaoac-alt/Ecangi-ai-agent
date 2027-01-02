package org.ecangi.agent.iaaa.governance

import org.ecangi.agent.cleanv2.tr

/**
 * PRC-02, 03, 16, 20: every way out of the phone. A source file that opens a connection and is not listed here fails
 * the
 * build's own test, so no connector can be added without saying where it goes, what it carries and what guards it.
 */
internal object OutboundRoutes {
    /** What stands between his data and the service. */
    enum class Guard {
        /** Private values replaced and the request read again ([OutboundGuard]). */
        HIDDEN,
        /** A query from which secrets are removed ([OutboundPolicy.forSearch]). */
        CLEANED,
        /** Only what he saw on a card or gave himself. */
        APPROVED,
        /** Carries no words of his: a balance, a list of models, a public notice. */
        NOTHING_OF_HIS
    }

    data class Route(val file: String, val service: () -> String, val carries: () -> String, val guard: Guard)

    val all = listOf(
        Route("DeepSeekNativeProvider", { "DeepSeek" }, { tr("رسالتك وما يلزم للجواب عنها") }, Guard.HIDDEN),
        Route("OpenAiCompatibleProvider", { tr("نماذجك البديلة") }, { tr("رسالتك، أو سؤالك وحده إن لم تسمح بأكثر") },
            Guard.HIDDEN),
        Route("GeminiVisionClient", { "Google Gemini" },
            { tr("الصور والتسجيلات والصفحات التي ترفقها أو توافق عليها") }, Guard.HIDDEN),
        Route("WebSearchNativeTool", { "Tavily / Exa / DuckDuckGo / Wikipedia" }, { tr("كلمات البحث") }, Guard.CLEANED),
        Route("ExaPages", { "Exa" }, { tr("كلمات البحث") }, Guard.CLEANED),
        Route("SafePublicPageFetcher", { tr("موقع الصفحة") }, { tr("عنوان الصفحة فقط") }, Guard.APPROVED),
        Route("ComposioClient", { "Composio" }, { tr("ما تطلب تنفيذه في تطبيقاتك المرتبطة") }, Guard.APPROVED),
        Route("ComposioAccounts", { "Composio" }, { tr("طلب ربط حساب أو فصله أو قراءة حالته") }, Guard.NOTHING_OF_HIS),
        Route("ComposioAttachmentTransport", { "Composio" },
            { tr("الملف الذي توافق على إرساله، بلا مكان الصورة ووقتها") }, Guard.APPROVED),
        Route("McpTransport", { tr("خوادم الأدوات التي أضفتها") }, { tr("ما تراه على بطاقة الموافقة") },
            Guard.APPROVED),
        Route("WhatsAppGateway", { "WhatsApp" }, { tr("الرسالة التي توافق على إرسالها") }, Guard.APPROVED),
        Route("McpRegistrySource", { "registry.modelcontextprotocol.io" }, { tr("وصف الأداة التي تبحث عنها") },
            Guard.CLEANED),
        Route("ServiceCredentialCheck", { "DeepSeek / Gemini / Tavily / Composio" },
            { tr("مفتاح الخدمة في طلب تحقق تأذن به، دون محادثاتك") }, Guard.APPROVED),
        Route("UsageLedger", { "DeepSeek" }, { tr("سؤال عن رصيدك فقط") }, Guard.NOTHING_OF_HIS),
        Route("ProviderCatalog", { tr("مواقع النماذج") }, { tr("طلب قائمة النماذج") }, Guard.NOTHING_OF_HIS),
        Route("TrustedFreeContract", { "OpenRouter" }, { tr("سؤال عن حدود المفتاح") }, Guard.NOTHING_OF_HIS),
        Route("MeaningFiles", { "Hugging Face" }, { tr("طلب تنزيل نموذج الذاكرة مرة واحدة") }, Guard.NOTHING_OF_HIS),
        Route("FreeProviderRuntime", { "OpenRouter" }, { tr("سؤال عن حدود المفتاح") }, Guard.NOTHING_OF_HIS)
    )

    /** One line for each service he can read in "Where is your data?". */
    fun lines(): List<String> = all.distinctBy { it.service() to it.carries() }.map {
        it.service() + ": " + it.carries() + "." }
}

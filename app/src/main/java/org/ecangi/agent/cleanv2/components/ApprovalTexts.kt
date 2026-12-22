package org.ecangi.agent.cleanv2.components

private const val SAVE_FILE_TITLE = "Approve saving a file?"

private val TITLES: Map<String, String> = mapOf(
    "composio_execute" to "Approve external action?",
    "forget" to "Approve deleting memory?",
    "remember" to "Approve saving to memory?",
    "web_search" to "الموافقة على إرسال عبارة البحث؟ / Approve sending this search query?",
    "read_web_page" to "Approve opening this page?",
    org.ecangi.agent.iaaa.photos.PhotoVisionApproval.TOOL to
        "الموافقة على إرسال الصور إلى Gemini؟ / Approve sharing photos with Gemini?",
    org.ecangi.agent.iaaa.tools.PdfVisionConsent.TOOL to
        "هل توافق على إرسال الصفحات الممسوحة؟ / Send scanned pages for OCR?",
    "create_document" to "الموافقة على إنشاء المستند؟",
    "council_ask" to "الموافقة على سؤال أكثر من نموذج؟ / Approve asking several models?",
    "mcp_act" to "الموافقة على استعمال أداة خارجية؟ / Approve this external tool call?",
    "mcp_read" to "الموافقة على قراءة من خادم خارجي؟ / Approve reading from an external server?",
    "mcp_discover" to "الموافقة على البحث في سجل الخوادم؟ / Approve searching the server registry?",
    "tool_find" to "الموافقة على البحث عن أدوات لهذه المهمة؟ / Approve searching for tools for this task?",
    "mcp_add_server" to "الموافقة على إضافة خادم أدوات؟ / Approve adding this tool server?"
)

/** What the amber approval dialog says for each tool, in Arabic and English (and French where written). */
internal fun approvalTitle(tool: String): String = TITLES[tool] ?: SAVE_FILE_TITLE

private val EXPLANATIONS: Map<String, String> = mapOf(
    "composio_execute" to "Review this action and the account that will be used.",
    "forget" to "These memory entries will be deleted:",
    "remember" to "The agent wants to keep this in its long-term memory. It may come from a page or " +
        "document it read, so check that it is really yours:",
    "web_search" to "اطّلع Eagle على بيانات خاصة في هذا الطلب. راجع العبارة التي ستُرسَل إلى خدمة البحث. / " +
        "Eagle read private material in this request. Review the query that would leave your phone.",
    "read_web_page" to "This address was not written by you and did not come from a search result. " +
        "Opening it could send information to that site. Address:",
    org.ecangi.agent.iaaa.tools.PdfVisionConsent.TOOL to
        "ستُرسل الصفحات الممسوحة من هذا الملف للتحليل. اسم الملف وعدد صفحاته: / " +
        "Scanned pages of this file will be sent for OCR. File name and total pages:",
    "create_document" to "رح ينحفظ هذا المحتوى كمستند على تلفونك:",
    "council_ask" to "سيُرسَل هذا النص بالضبط إلى أكثر من شركة، وقد يكلّف. " +
        "قد يحوي تفاصيل من محادثتك إن وضعها النموذج فيه، " +
        "فاقرأه قبل الموافقة؛ ولا يُرسَل غيره. / Exactly this text goes to more than one company, and it may cost. " +
        "It may contain details from your chat if the model put them there, so read it first; nothing else is sent. " +
        "/ Ce texte exact est envoyé à plusieurs sociétés, avec un coût possible. Lisez-le avant d'approuver:",
    "mcp_act" to "سيُرسَل هذا الطلب إلى خادم خارجي، وقد يغيّر شيئًا هناك أو يكلّف. " +
        "راجع الخادم والأداة والمدخلات. / " +
        "This request goes to an outside server and may change something there or cost money. " +
        "Check the server, tool and input:",
    "mcp_read" to "سيُرسَل هذا الطلب إلى خادم خارجي لقراءة معلومات فقط، فالخادم يصرّح بأن هذه الأداة لا تغيّر شيئًا، " +
        "لكنه سيرى المدخلات. راجع الخادم والأداة والمدخلات. / " +
        "This request goes to an outside server to read information only; the server declares this tool " +
        "changes nothing, but it will see the input. Check the server, tool and input:",
    "mcp_discover" to "ستُرسَل عبارة البحث هذه إلى سجل خوادم MCP الرسمي لإيجاد خوادم؛ لن يُضاف شيء ولن يُشغَّل شيء. / " +
        "This search phrase goes to the official MCP server registry to find servers; nothing is added or run:",
    "tool_find" to "اطّلع Eagle على محتوى خاص أو خارجي في هذا الطلب. ستُرسَل هذه الأوصاف وحدها إلى Composio، " +
        "والموضوع بين القوسين إلى سجل خوادم MCP؛ ولن يُشغَّل شيء. / " +
        "Eagle read private or outside content in this request. Only these descriptions go to Composio, and the " +
        "topic in brackets to the MCP server registry; nothing is run:",
    "mcp_add_server" to "ستُضاف هذه الوجهة إلى قائمة الخوادم، ولن يعمل منها شيء دون موافقتك. / " +
        "This address will be added to the server list; nothing from it runs without your approval:",
    org.ecangi.agent.iaaa.photos.PhotoVisionApproval.TOOL to
        "ستُرسَل الصور المذكورة والسؤال إلى Google للتحليل. اختر الرفض إذا لم توافق. / " +
        "The listed photos and question will be sent to Google for analysis."
)

internal fun approvalExplanation(tool: String): String = EXPLANATIONS[tool] ?: "This text will be saved as a file:"

/** Pure: one language only (owner's test, Dec 11 2026): "عربي / English" shows the Arabic half on an Arabic screen. */
internal fun oneLanguage(text: String, arabic: Boolean): String {
    val parts = text.split(" / ", limit = 2)
    if (parts.size < 2) return text
    val (first, second) = parts[0] to parts[1]
    val firstIsArabic = first.any { it in '\u0600'..'\u06FF' }
    return if (arabic == firstIsArabic) first else second
}

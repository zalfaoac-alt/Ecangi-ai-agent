package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.latin

private const val SAVE_FILE_TITLE = "Approve saving a file?"
private const val SAVE_FILE_BODY = "This text will be saved as a file:"
private const val GENERIC_TITLE = "الموافقة على هذا الإجراء؟ / Approve this action?"
private const val GENERIC_BODY =
    "راجع ما سيحدث بالتحديد قبل الموافقة: / Review exactly what will happen before you approve:"

private val TITLES: Map<String, String> = mapOf(
    "advanced_reason" to "هل توافق على تحليل إضافي متقدم؟ / Approve additional advanced reasoning?",
    "controlled_improvement" to "هل توافق على تجربة تحسين محلية؟ / Approve a local improvement experiment?",
    "dial" to "هل أجهّز لك الاتصال؟ / Prepare this call?",
    "compose_message" to "هل أجهّز لك هذه الرسالة؟ / Prepare this message?",
    "set_alarm" to "هل أضبط المنبّه؟ / Set this alarm?",
    "set_timer" to "هل أبدأ المؤقّت؟ / Start this timer?",
    "add_calendar_event" to "هل أضيف هذا الحدث إلى التقويم؟ / Add this event to your calendar?",
    "screen_tap" to "هل أضغط على الشاشة؟ / Tap the screen?",
    "screen_type" to "هل أكتب هذا النص في التطبيق؟ / Type this text in the app?",
    "composio_execute" to "الموافقة على إجراء في تطبيق خارجي؟ / Approve external action?",
    "forget" to "Approve deleting memory?",
    "remember" to "Approve saving to memory?",
    "web_search" to "الموافقة على إرسال عبارة البحث؟ / Approve sending this search query?",
    "read_web_page" to "Approve opening this page?",
    org.ecangi.agent.iaaa.photos.PhotoVisionApproval.TOOL to
        "الموافقة على إرسال الصور إلى Gemini؟ / Approve sharing photos with Gemini?",
    org.ecangi.agent.iaaa.tools.PdfVisionConsent.TOOL to
        "هل توافق على إرسال الصفحات الممسوحة؟ / Send scanned pages for OCR?",
    org.ecangi.agent.cleanv2.OtherProjectConsent.ALL to "هل أبحث خارج هذا المشروع؟ / Search outside this project?",
    org.ecangi.agent.cleanv2.OtherProjectConsent.TOOL to "هل أفتح هذا الملف هنا؟ / Open this file here?",
    "create_document" to "هل أنشئ هذا المستند؟ / Create this document?",
    "edit_document" to "هل أعمل نسخة معدّلة من هذا الملف؟ / Make a changed copy of this file?",
    "commitment_decide" to "هل أسجّل قرارك في هذا الوعد؟ / Record your decision on this commitment?",
    "council_ask" to "الموافقة على سؤال أكثر من نموذج؟ / Approve asking several models?",
    "mcp_act" to "الموافقة على استعمال أداة خارجية؟ / Approve this external tool call?",
    "mcp_read" to "الموافقة على قراءة من خادم خارجي؟ / Approve reading from an external server?",
    "mcp_discover" to "الموافقة على البحث في سجل الخوادم؟ / Approve searching the server registry?",
    "tool_find" to "الموافقة على البحث عن أدوات لهذه المهمة؟ / Approve searching for tools for this task?",
    "model_use" to "هل أشغّل هذا النموذج؟ / Use this model?",
    "mcp_add_server" to "الموافقة على إضافة خادم أدوات؟ / Approve adding this tool server?"
)

/** What the amber approval dialog says for each tool, in Arabic and English; its French is in the dictionary. */
internal fun approvalTitle(tool: String): String =
    TITLES[tool] ?: if (tool == "save_to_file") SAVE_FILE_TITLE else GENERIC_TITLE

private val EXPLANATIONS: Map<String, String> = mapOf(
    "advanced_reason" to "سيُعاد إرسال سؤالك الحالي إلى المزود المختار لثلاثة مسارات على الأكثر، وقد تُحتسب كلفة. لا بحث خارجي. / Your current question will be sent to the selected provider for at most three paths and may incur usage. No external research.",
    "controlled_improvement" to "ستُجرى تجربة اصطناعية محلية ويُحفظ سجل نتيجتها فقط. لن تتغير الإعدادات أو الصلاحيات. / An offline synthetic experiment will run and only its evidence record will be saved. No settings or permissions will change.",
    "model_use" to "سيجيبك هذا النموذج، وتصل كلمات محادثاتك إلى خدمته. تستطيع الرجوع عنه من الإعدادات. / " +
        "This model will answer you, and the words of your conversations reach its service. You can change back in the settings.",
    "dial" to "أفتح لوحة الاتصال فقط؛ لن أتصل أنا، فالضغط على زر الاتصال بيدك. / " +
        "I only open the dialer; I never place the call, you press Call yourself.",
    "compose_message" to "أجهّز الرسالة للمراجعة؛ لن أرسلها أنا، فالإرسال بيدك. / " +
        "I only prepare the message for you to check; I never send it, you do.",
    "set_alarm" to "سأضبط منبّهًا في تطبيق الساعة. / I will set an alarm in the clock app.",
    "set_timer" to "سأبدأ مؤقّتًا في تطبيق الساعة. / I will start a timer in the clock app.",
    "add_calendar_event" to "سأفتح التقويم بحدث جديد جاهز لتحفظه أنت. / " +
        "I will open the calendar with a new event ready for you to save.",
    "screen_tap" to "سيضغط Eagle على عنصر في التطبيق المفتوح. / Eagle will tap an item in the open app.",
    "screen_type" to "سيكتب Eagle هذا النص في التطبيق المفتوح. / Eagle will type this text in the open app.",
    "composio_execute" to "راجع الإجراء والحساب الذي سيُستعمل. / Review this action and the account that will be used.",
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
    "create_document" to "سيُحفظ هذا المحتوى كمستند على هاتفك: / This content will be saved as a document on your phone:",
    "edit_document" to "هذا ما سيتغيّر، والملف الأصلي يبقى كما هو: / " +
        "This is what changes; the original stays as it is:",
    "commitment_decide" to "هذا ما سيُسجَّل: / This is what will be recorded:",
    "council_ask" to "سيُرسَل هذا النص بالضبط إلى أكثر من شركة، وقد يكلّف. " +
        "قد يحوي تفاصيل من محادثتك إن وضعها النموذج فيه، " +
        "فاقرأه قبل الموافقة؛ ولا يُرسَل غيره. / Exactly this text goes to more than one company, and it may cost. " +
        "It may contain details from your chat if the model put them there, so read it first; nothing else is sent:",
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
    org.ecangi.agent.cleanv2.OtherProjectConsent.ALL to
        "هذه المحادثة داخل مشروع. إذا وافقت يبحث Eagle في باقي مشاريعك ومحادثاتك لهذا الجواب فقط. / " +
        "This chat belongs to a project. If you agree, Eagle searches your other projects and chats for this answer only.",
    org.ecangi.agent.cleanv2.OtherProjectConsent.TOOL to
        "الملف من مكان آخر غير هذه المحادثة. إذا وافقت يقرؤه Eagle هنا، ولا ينتقل من مكانه. / " +
        "The file comes from another place than this chat. If you agree, Eagle reads it here; it stays where it is.",
    org.ecangi.agent.iaaa.photos.PhotoVisionApproval.TOOL to
        "ستُرسَل الصور المذكورة والسؤال إلى Google للتحليل. اختر الرفض إذا لم توافق. / " +
        "The listed photos and question will be sent to Google for analysis."
)

internal fun approvalExplanation(tool: String): String =
    EXPLANATIONS[tool] ?: if (tool == "save_to_file") SAVE_FILE_BODY else GENERIC_BODY

/** Pure: one language only (owner's test, Dec 11 2026): "عربي / English" shows the Arabic half on an Arabic screen. */
internal fun oneLanguage(text: String, arabic: Boolean): String {
    val parts = text.split(" / ", limit = 2)
    if (parts.size < 2) return text
    val (first, second) = parts[0] to parts[1]
    val firstIsArabic = first.any { it in '\u0600'..'\u06FF' }
    return if (arabic == firstIsArabic) first else second
}

/** Tools whose English wording is the canonical one: an Arabic screen still shows them in Arabic. */
private val ARABIC_TITLES = mapOf(
    "save_to_file" to "الموافقة على حفظ ملف؟", "remember" to "الموافقة على الحفظ في الذاكرة؟",
    "forget" to "الموافقة على حذف من الذاكرة؟", "read_web_page" to "الموافقة على فتح هذه الصفحة؟"
)
private val ARABIC_BODIES = mapOf(
    "save_to_file" to "سيُحفظ هذا النص كملف على هاتفك:", "remember" to "يريد الوكيل حفظ هذا في ذاكرته الدائمة. راجعه:",
    "forget" to "ستُحذف هذه الإدخالات من الذاكرة:",
    "read_web_page" to "هذا العنوان لم تكتبه أنت ولم يأتِ من نتيجة بحث. فتحه قد يُرسل معلومات إلى ذلك الموقع. العنوان:"
)

/** Every Arabic approval text, so a test can check that each has its French. */
internal fun approvalArabicTexts(): List<String> = ARABIC_TITLES.values + ARABIC_BODIES.values +
    (TITLES.values + EXPLANATIONS.values + GENERIC_TITLE + GENERIC_BODY).filter { " / " in it }.map {
        oneLanguage(it, true) }

private fun inLanguage(known: String?, both: String, arabic: Boolean): String {
    val words = known ?: oneLanguage(both, true)
    return if (arabic) words else latin(words, oneLanguage(both, false))
}

/** What the dialog shows: one language, the owner's. */
internal fun approvalTitleIn(tool: String, arabic: Boolean): String =
    inLanguage(ARABIC_TITLES[tool], approvalTitle(tool), arabic)

internal fun approvalBodyIn(tool: String, arabic: Boolean): String =
    inLanguage(ARABIC_BODIES[tool], approvalExplanation(tool), arabic)

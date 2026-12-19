package org.ecangi.agent.iaaa.mcp

/** Plain-language text for the tools screen. English is the base; Arabic is its translation. */
internal object McpLabels {
    fun summary(green: Int, yellow: Int, red: Int, arabic: Boolean): String =
        if (arabic) "أخضر $green · أصفر $yellow · أحمر $red" else "green $green · yellow $yellow · red $red"

    fun error(code: String?, arabic: Boolean): String? {
        if (code == null) return null
        val en = when {
            code == "AUTH" -> "this server needs a sign-in, which Eagle does not support here yet"
            code == "BAD_URL" -> "the address must be a plain https link"
            code == "ALREADY_ADDED" -> "this server is already in the list"
            code == "TOO_MANY_SERVERS" -> "the list is full"
            code == "UNSUPPORTED_VERSION" -> "the server uses a protocol version Eagle does not know"
            code == "NO_TOOLS" -> "the server offers no tools"
            code == "NETWORK" -> "could not reach the server"
            code == "RATE_LIMITED" -> "the server asked Eagle to slow down"
            code.startsWith("HTTP_") -> "the server answered with an error (${code.removePrefix("HTTP_")})"
            code == "FIXTURE_INVALID" -> "the test is not valid: the expected text must be 4+ characters and not appear in the question or tool text"
            code == "NOT_READ_ONLY" -> "only tools that say they are read-only can have a test"
            code == "UNKNOWN_TOOL" -> "the server has no tool with this name; check the server first"
            code == "OUTCOME_UNKNOWN" -> "the result of the last call is unknown; look at the other end before repeating"
            code == "OUTCOME_UNKNOWN_DO_NOT_REPEAT" -> "this exact call was sent and its result is unknown, so it is not repeated"
            else -> "the check failed ($code)"
        }
        if (!arabic) return en
        return when {
            code == "AUTH" -> "هذا الخادم يطلب تسجيل دخول، وإيجل لا يدعمه هنا بعد"
            code == "BAD_URL" -> "يجب أن يكون العنوان رابط https عاديًا"
            code == "ALREADY_ADDED" -> "هذا الخادم موجود في القائمة"
            code == "TOO_MANY_SERVERS" -> "القائمة ممتلئة"
            code == "UNSUPPORTED_VERSION" -> "الخادم يستعمل إصدار بروتوكول لا يعرفه إيجل"
            code == "NO_TOOLS" -> "الخادم لا يقدّم أدوات"
            code == "NETWORK" -> "تعذّر الوصول إلى الخادم"
            code == "RATE_LIMITED" -> "طلب الخادم من إيجل التمهّل"
            code.startsWith("HTTP_") -> "ردّ الخادم بخطأ (${code.removePrefix("HTTP_")})"
            code == "FIXTURE_INVALID" -> "الاختبار غير صالح: النص المتوقع 4 أحرف فأكثر ولا يرد في السؤال أو وصف الأداة"
            code == "NOT_READ_ONLY" -> "الاختبار للأدوات التي تعلن أنها للقراءة فقط"
            code == "UNKNOWN_TOOL" -> "لا توجد أداة بهذا الاسم؛ افحص الخادم أولًا"
            code == "OUTCOME_UNKNOWN" -> "نتيجة آخر استدعاء مجهولة؛ تحقّق من الطرف الآخر قبل التكرار"
            code == "OUTCOME_UNKNOWN_DO_NOT_REPEAT" -> "أُرسل هذا الاستدعاء نفسه ونتيجته مجهولة، فلن يُكرَّر"
            else -> "فشل الفحص ($code)"
        }
    }
}

package org.ecangi.agent.execution

import org.ecangi.agent.iaaa.NativeToolCall
import org.json.JSONObject

/**
 * One explicit owner's instruction authorizes scoped internal filesystem writes.
 * Untrusted web/tool output and the model's own tool arguments do not extend it.
 * Third-party communications and financial operations always require two steps.
 */
object OwnerIntentPolicy {
    private val save = Regex("(?i)\\b(save|write|create|export|generate)\\b|احفظ|اكتب|أنشئ|انشئ|صدّر")
    private val folderCreate = Regex("(?i)\\b(create|make|add)\\b|أنشئ|انشئ|اعمل")
    private val folderMove = Regex("(?i)\\b(move|relocate|transfer)\\b|انقل|نقل")
    private val folderOrganize = Regex("(?i)\\b(organize|sort|arrange|classify)\\b|نظّم|نظم|رتّب|رتب|فرز")
    private val removal = Regex("(?i)\\b(delete|remove|erase|trash)\\b|احذف|أحذف|امسح|إزالة|ازل|أزل")
    private val memory = Regex("(?i)\\b(remember|memorize)\\b|تذكّر|تذكر|احفظ المعلومة")
    private val folderNoun = Regex("(?i)\\b(folder|file|document|photo|picture|image)\\b|مجلد|ملف|مستند|صور|صورة")
    private val explicitSafScope = Regex("(?i)\\b(folder|file|document|directory)\\b|مجلد|ملف|مستند")
    private val navigate = Regex("(?i)\\b(open|launch|navigate|go to)\\b|افتح|أفتح|اذهب|روح|ادخل")
    private val uiAction = Regex("(?i)\\b(click|tap|type|scroll|press|select)\\b|اضغط|انقر|أكتب|اكتب|مرر|اختار")
    private val screen = Regex("(?i)\\b(screen|display|interface)\\b|شاشة|واجهه|واجهة")

    private val finance = Regex(
        "(?i)\\b(payment|pay|purchase|invoice|billing|subscription|bank|transfer|investment|financial|contract|agreement|signature)\\b|" +
            "دفع|ادفع|اشتراك|فاتورة|تحويل|مالي|بنكي|حسابات|شراء|عقد|توقيع|استثمار")
    private val external = Regex(
        "(?i)\\b(email|mail|send|reply|forward|call|message|sms|whatsapp|publish|post|share)\\b|" +
            "ارسل|أرسل|رسالة|بريد|مراسلة|اتصل|انشر|شارك")

    fun requiresTwoStep(command: String, toolName: String): Boolean =
        toolName.startsWith("gmail_modify") ||
            toolName in setOf("send_email", "send_sms", "make_phone_call", "external_post",
                "financial_transaction", "modify_financial_record") ||
            finance.containsMatchIn(command) ||
            (external.containsMatchIn(command) && toolName !in
                setOf("gmail_search", "gmail_read_message", "web_search", "read_web_page",
                    "fetch_raw_public_page", "search_and_index_public_web"))

    /**
     * The owner must identify the action and resource type. A generic 'help'
     * prompt or instructions injected into a document cannot grant write access.
     */
    fun canExecuteInternal(command: String, call: NativeToolCall,
                           arguments: JSONObject): Boolean {
        val text = command.take(4000)
        // Labelled finance/third-party UI controls are consequential actions.
        if (requiresTwoStep(text +
            (if (call.name == "accessibility_one_action") " " + arguments.toString() else ""),
            call.name)) return false
        if (text.isBlank()) return false
        return when (call.name) {
            "save_to_file", "export_local_document" -> save.containsMatchIn(text)
            "remember_approved_fact" -> memory.containsMatchIn(text)
            "create_authorized_subfolder" ->
                folderCreate.containsMatchIn(text) && folderNoun.containsMatchIn(text)
            "move_authorized_document" ->
                folderMove.containsMatchIn(text) && folderNoun.containsMatchIn(text)
            "organize_authorized_folder" ->
                folderOrganize.containsMatchIn(text) && folderNoun.containsMatchIn(text)
            "delete_authorized_documents" ->
                removal.containsMatchIn(text) && explicitSafScope.containsMatchIn(text)
            "navigate_device" -> navigate.containsMatchIn(text)
            "read_active_screen_tree" -> screen.containsMatchIn(text) &&
                Regex("(?i)\\b(read|inspect|show|scan)\\b|اقرأ|افحص|اعرض|شوف").containsMatchIn(text)
            "accessibility_one_action" -> uiAction.containsMatchIn(text) &&
                (arguments.optString("action") != "type_text" ||
                    arguments.optString("value").isNotBlank())
            "delete_saved_file" ->
                removal.containsMatchIn(text) &&
                    arguments.optString("filename").takeIf { it.isNotBlank() }
                        ?.let { text.contains(it) } == true
            else -> false
        }
    }
}

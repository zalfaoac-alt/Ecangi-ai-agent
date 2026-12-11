package org.ecangi.agent.iaaa.composio

import android.content.Context
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runInterruptible
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.live.LiveExecutionJournal
import org.ecangi.agent.iaaa.modules.AgentModule
import org.ecangi.agent.iaaa.modules.ModuleRisk
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.coroutineContext

internal class ComposioModule(
    private val hasKey: () -> Boolean,
    private val discover: (String) -> List<ComposioClient.Hit>,
    private val catalog: () -> List<ComposioClient.Toolkit>,
    private val link: (String) -> String,
    private val ownerText: suspend () -> String?,
    private val execution: NativeTool? = null
) : AgentModule {
    private constructor(keys: ComposioKey, context: Context) : this(keys::present,
        { query -> keys.client().search(query) }, { keys.client().toolkits() }, { toolkit -> keys.client().link(toolkit) },
        { coroutineContext[PhoneIntents.Owner]?.text }, ComposioExecutionTool(keys, context))
    constructor(context: Context) : this(ComposioKey(context), context.applicationContext)

    override val id = ID
    override val name = "Composio"
    override val description = "Discover app tools and prepare a connection for the owner."
    override val risk = ModuleRisk.LOW
    override val androidPermissions = emptyList<String>()
    override val available: Boolean get() = hasKey()
    override fun start() = Unit
    override fun stop() = clearConnection()

    override val tools = listOf(
        tool("composio_search", "Discover external app tools with a short English search query for the current owner request.", "use_case") { value ->
            if (value.length !in 2..200 || value.any { it !in ' '..'~' } ||
                value.none { it in 'a'..'z' || it in 'A'..'Z' }) return@tool denied("INVALID_ARGUMENT")
            runInterruptible(Dispatchers.IO) { results(discover(value), catalog()) }
        },
        tool("composio_connect", "Prepare a connection link the owner can open in the chat or in Settings.", "toolkit") { value ->
            if (!ComposioClient.id(value) || !externalId(value)) return@tool denied("TOOLKIT_UNAVAILABLE")
            if (coroutineContext[ComposioRun]?.reserveLink(value) == false)
                return@tool linkFailure(value, "LINK_ALREADY_ATTEMPTED")
            val url = runInterruptible(Dispatchers.IO) {
                if (catalog().none { it.slug == value && it.enabled && !it.noAuth && !it.connected }) null
                else link(value)
            } ?: return@tool linkFailure(value, "TOOLKIT_UNAVAILABLE")
            if (!available) return@tool linkFailure(value, "AUTH")
            setConnection(Connection(value, url, System.nanoTime() + TimeUnit.MINUTES.toNanos(5),
                coroutineContext[LiveExecutionJournal]))
            JSONObject().put("success", true).put("toolkit", value)
                .put("status", "pending_owner_connection").put("connection_ready_in_settings", true).toString()
        }
    ) + listOfNotNull(execution)

    override val toolPermissions = tools.associate {
        it.definition.name to if (it.definition.name == ComposioExecutionTool.NAME) ToolPermission.NATIVE_PAYLOAD_APPROVAL else ToolPermission.READ_ONLY
    }

    private fun tool(name: String, description: String, field: String, action: suspend (String) -> String) = object : NativeTool {
        override val definition = ToolDefinition(name, description, JSONObject().put("type", "object")
            .put("properties", JSONObject().put(field, JSONObject().put("type", "string")))
            .put("required", JSONArray().put(field)).put("additionalProperties", false))
        override suspend fun execute(arguments: JSONObject): String {
            if (!available) return denied("AUTH")
            if (coroutineContext[PhoneIntents.UnattendedKey] != null || ownerText().isNullOrBlank())
                return denied("PERMISSION_DENIED")
            val value = (arguments.opt(field) as? String)?.trim()?.takeIf { arguments.length() == 1 && it.isNotEmpty() }
                ?: return denied("INVALID_ARGUMENT")
            return try {
                action(value)
            } catch (e: ComposioFailure) {
                if (name == "composio_connect") linkFailure(value, e.code.name, e)
                else JSONObject(denied(e.code.name)).put("retry_after_seconds", e.retryAfterSeconds).toString()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                if (name == "composio_connect") linkFailure(value, "PROVIDER") else denied("PROVIDER")
            }
        }
    }

    private fun results(hits: List<ComposioClient.Hit>, toolkitList: List<ComposioClient.Toolkit>): String {
        val toolkits = toolkitList.filter { it.enabled && externalId(it.slug) }.associateBy { it.slug }
        val rows = JSONArray()
        var size = 0
        hits.filter { it.toolkit in toolkits && externalId(it.slug) }
            .sortedByDescending { it.connected || toolkits[it.toolkit]?.noAuth == true }.forEach { hit ->
                val json = JSONObject().put("tool_slug", hit.slug).put("toolkit", hit.toolkit)
                    .put("description", hit.description).put("input_schema", hit.schema)
                    .put("connected", hit.connected).put("no_auth", toolkits[hit.toolkit]?.noAuth == true)
                val bytes = json.toString().length + 1
                if (size + bytes <= 6_500) { rows.put(json); size += bytes }
            }
        return JSONObject().put("success", true).put("tools", rows).toString()
    }

    class Connection(val toolkit: String, val url: String, val expiresAtNanos: Long,
                     private val origin: LiveExecutionJournal?) {
        fun belongsTo(turn: LiveExecutionJournal?) = origin != null && origin === turn
    }

    companion object {
        const val ID = "composio"
        private val pending = MutableStateFlow<Connection?>(null)
        val connection: StateFlow<Connection?> = pending
        @Synchronized private fun setConnection(value: Connection) { pending.value = value }
        @Synchronized fun clearConnection() { pending.value = null }
        @Synchronized fun takeConnection(expected: Connection): String? {
            if (pending.value != expected) return null
            pending.value = null
            return expected.url.takeIf { expected.expiresAtNanos - System.nanoTime() > 0L }
        }

        private fun denied(code: String) = JSONObject().put("success", false).put("error", JSONObject().put("code", code)).toString()
        private fun linkFailure(toolkit: String, code: String, failure: ComposioFailure? = null) =
            JSONObject(denied(code)).put("toolkit", toolkit).put("http_status", failure?.httpStatus)
                .put("diagnostic", failure?.diagnostic).put("retry_after_seconds", failure?.retryAfterSeconds).toString()

        /** Only verified status and fixed messages cross into chat; no raw provider text or OAuth URLs. */
        fun linkFailureNotice(output: String, arabic: Boolean): String? {
            val receipt = try { JSONObject(output) } catch (_: org.json.JSONException) { return null }
            if (receipt.opt("success") != false) return null
            val code = receipt.optJSONObject("error")?.optString("code") ?: return null
            if (code == "LINK_ALREADY_ATTEMPTED") return null
            val app = receipt.optString("toolkit").takeIf(ComposioClient::id) ?: "Composio"
            val status = receipt.optInt("http_status").takeIf { it in 400..599 }?.let { " (HTTP $it)" }.orEmpty()
            fun text(ar: String, en: String) = if (arabic) ar else en
            val reason = when {
                receipt.optString("diagnostic") == "SESSION_CONFIG_UNCONFIRMED" ->
                    text("لم يؤكّد Composio أن إعدادات الجلسة آمنة. تحقّق من تحديث إيغل ثم اطلب الربط مجدداً.",
                         "Composio did not confirm a safe session. Check for an Eagle update before asking to connect again.")
                code == "AUTH" -> text("راجِع مفتاح Composio في الإعدادات؛ تعذّر التحقّق منه.",
                                       "Check your Composio key in Settings; authentication failed.")
                code == "NETWORK" -> text("تعذّر الاتصال بخدمة Composio. تحقّق من الإنترنت ثم اطلب الربط مجدداً.",
                                          "Could not reach Composio. Check your internet connection before asking to connect again.")
                code == "RATE_LIMIT" -> text("بلغت طلبات الربط حدّ Composio. انتظر قليلاً ثم اطلب الربط مجدداً.",
                                             "Composio rate-limited the connection request. Wait before asking again.")
                code == "TOOLKIT_UNAVAILABLE" -> text("لم يعرض Composio التطبيق كخيار متاح للربط. تحقّق من تفعيله أو من وجود حساب مرتبط.",
                                                       "Composio did not list the app as connectable. Check if it is enabled or already connected.")
                code == "NOT_FOUND" -> text("لم يجد Composio التطبيق أو جلسة الربط. تحقّق من التطبيق ثم اطلب الربط مجدداً.",
                                            "Composio could not find the app or session. Check the app before asking again.")
                code == "PERMISSION_DENIED" -> text("اطلب الربط في محادثة مفتوحة وأنت حاضر.",
                                                    "Request the connection in an attended chat.")
                status.isNotEmpty() -> text("رفض Composio طلب الربط. تحقّق من إعداد الربط لهذا التطبيق.",
                                             "Composio rejected the connection request. Check the app's connection settings.")
                else -> text("لم أحصل على رابط ربط صالح من Composio. اطلب الربط مجدداً إن استمرّ التعذّر.",
                             "Composio did not return a usable connection link. Ask to connect again if needed.")
            }
            return text("تعذّر ربط $app$status: $reason", "Could not connect $app$status: $reason")
        }

        // Official Composio session meta-tool namespace, not intent classification.
        private fun externalId(value: String) = !value.startsWith("COMPOSIO_", ignoreCase = true)
    }
}

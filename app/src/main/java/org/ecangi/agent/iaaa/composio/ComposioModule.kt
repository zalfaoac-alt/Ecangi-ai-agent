package org.ecangi.agent.iaaa.composio

import org.ecangi.agent.cleanv2.latin
import org.ecangi.agent.cleanv2.words
import android.content.Context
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
    private val execution: NativeTool? = null,
    private val toolkitStatus: (String) -> ComposioClient.Toolkit? = {
        slug -> catalog().singleOrNull { ComposioOffers.key(it.slug) == slug } }
) : AgentModule {
    private constructor(keys: ComposioKey, context: Context) : this(keys::present,
        { query -> keys.client().search(query) }, { keys.client().toolkits() },
            { toolkit -> keys.client().link(toolkit) },
        { coroutineContext[PhoneIntents.Owner]?.text }, ComposioExecutionTool(keys, context),
        { slug -> keys.client().toolkits(slug).singleOrNull { ComposioOffers.key(it.slug) == slug } })
    constructor(context: Context) : this(ComposioKey(context), context.applicationContext)

    override val id = ID
    override val name = "Composio"
    override val description = "Discover app tools and prepare a connection for the owner."
    override val risk = ModuleRisk.LOW
    override val androidPermissions = emptyList<String>()
    override val available: Boolean get() = hasKey()
    override fun start() = Unit
    override fun stop() { clearConnection(); ComposioDiscovery.cancelAll() }

    override val tools = listOf(
        tool("composio_search", "Find tools for his connected apps (Gmail, Google Calendar, Google Drive and many " +
            "others) before saying that an app is out of reach. " +
            "Write use_case as a short English description without private details, and give the toolkit slug when the app is known: " +
            "its real connection status comes back. If it is connected but nothing matches, say so; an unknown status does not mean disconnected.",
            "use_case", withToolkit = true) { value, target ->
            if (value.length !in 2..200 || value.any { it !in ' '..'~' } ||
                value.none { it in 'a'..'z' || it in 'A'..'Z' }) return@tool denied("INVALID_ARGUMENT")
            val revision = handoff.revision()
            val (known, found) = stoppableExchange {
                val current = target?.let(toolkitStatus)
                if (current?.connected == true) clearConnectionFor(ComposioOffers.key(current.slug))
                val toolkits = if (target == null) catalog() else listOfNotNull(current)
                current to results(discover(value), toolkits)
            }
            found.optJSONArray("tools")?.let { rows -> coroutineContext[ComposioRun]?.discovered(
                (0 until rows.length()).mapNotNull { rows.optJSONObject(it)?.optString("tool_slug")?.takeIf(
                    ComposioClient::id) }) }
            if (target != null) {
                found.put("toolkit", target).put("connection_status", known?.connectionStatus ?: "unknown")
                val turn = coroutineContext[ComposioRun]
                val origin = coroutineContext[LiveExecutionJournal]
                if (known?.enabled == true && !known.noAuth && !known.connected &&
                    known.connectionStatus in ComposioLinkState.LINKABLE && origin != null &&
                    (found.optJSONArray("tools")?.length() ?: 0) > 0 && turn?.reserveLink(target) == true) {
                    try {
                        prepareLink(revision, target, origin)?.let { found.putConnectionStatus(it) }
                            ?: found.put("connection_error_code", "LINK_SCOPE_CHANGED")
                    } catch (e: ComposioFailure) {
                        found.put("connection_error_code", e.code.name)
                    }
                }
            }
            found.toString()
        },
        tool("composio_connect", "Check an app's current connection and, if needed, prepare the button he taps to connect it. Once per app in a request. " +
            "Say that he must tap Connect only when the result has status pending_owner_connection.", "toolkit") {
                input, _ ->
            val revision = handoff.revision()
            val value = ComposioOffers.key(input)
            if (!ComposioClient.id(value) || !ComposioOffers.isPublic(value)) return@tool denied("TOOLKIT_UNAVAILABLE")
            if (coroutineContext[ComposioRun]?.reserveLink(value) == false)
                return@tool linkFailure(value, "LINK_ALREADY_ATTEMPTED")
            val current = stoppableExchange { toolkitStatus(value) }
                ?: return@tool linkFailure(value, "TOOLKIT_UNAVAILABLE")
            if (!current.enabled || current.noAuth) return@tool linkFailure(value, "TOOLKIT_UNAVAILABLE")
            if (current.connected) {
                clearConnectionFor(value)
                return@tool JSONObject().put("success", true).put("toolkit", value)
                    .put("status", "already_connected").put("connection_status", "connected").toString()
            }
            if (current.connectionStatus == "unknown") return@tool linkFailure(value, "LINK_STATE_UNKNOWN")
            val status = prepareLink(revision, value, coroutineContext[LiveExecutionJournal])
                ?: return@tool linkFailure(value, "LINK_SCOPE_CHANGED")
            JSONObject().put("success", true).put("toolkit", value).put("connection_status", current.connectionStatus)
                .putConnectionStatus(status).toString()
        }
    ) + listOfNotNull(execution) + execution?.let { GmailTools(it).all }.orEmpty()

    // A link is a local, turn-bound handoff. Only the existing button consumes and opens it.
    private suspend fun prepareLink(revision: Long, toolkit: String, origin: LiveExecutionJournal?): String? {
        if (!handoff.isCurrent(revision)) return null
        val url = stoppableExchange { link(toolkit) }
        if (!available || !handoff.offer(revision, toolkit, url, origin)) return null
        return "pending_owner_connection"
    }

    private fun JSONObject.putConnectionStatus(status: String) =
        put("status", status).put("connection_ready_in_settings", true)

    override val toolPermissions = tools.associate {
        // The Gmail task tools run through composio_execute, which asks the owner itself when an approval is needed.
        it.definition.name to if (it.definition.name == ComposioExecutionTool.NAME ||
            it.definition.name in GmailTools.NAMES)
            ToolPermission.NATIVE_PAYLOAD_APPROVAL else ToolPermission.READ_ONLY
    }

    private fun tool(name: String, description: String, field: String, withToolkit: Boolean = false,
                     action: suspend (String, String?) -> String) = object : NativeTool {
        override val definition = ToolDefinition(name, description, JSONObject().put("type", "object")
            .put("properties", JSONObject().put(field, JSONObject().put("type", "string")).apply {
                if (withToolkit) put("toolkit", JSONObject().put("type", "string"))
            })
            .put("required", JSONArray().put(field)).put("additionalProperties", false))
        override suspend fun execute(arguments: JSONObject): String {
            if (!available) return denied("AUTH")
            if (coroutineContext[PhoneIntents.UnattendedKey] != null || ownerText().isNullOrBlank())
                return denied("PERMISSION_DENIED")
            val target = if (withToolkit && arguments.has("toolkit")) {
                (arguments.opt("toolkit") as? String)?.trim()
                    ?.takeIf { ComposioClient.id(it) && ComposioOffers.isPublic(it) }?.let(ComposioOffers::key)
                    ?: return denied("INVALID_ARGUMENT")
            } else null
            val value = (arguments.opt(field) as? String)?.trim()
                ?.takeIf { it.isNotEmpty() && arguments.length() == (if (target == null) 1 else 2) }
                ?: return denied("INVALID_ARGUMENT")
            return try {
                action(value, target)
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

    private fun results(hits: List<ComposioClient.Hit>, toolkitList: List<ComposioClient.Toolkit>): JSONObject {
        // Search returns e.g. GMAIL while the session catalog reports gmail. Tool slugs themselves stay unchanged.
        val toolkits = toolkitList.filter { it.enabled && ComposioOffers.isPublic(it.slug) }.associateBy {
            ComposioOffers.key(it.slug) }
        val rows = JSONArray()
        var size = 0
        hits.mapNotNull { hit -> ComposioOffers.offered(hit, toolkits)?.let { hit to it } }
            .sortedByDescending { (_, state) -> state.connected || state.noAuth }.forEach { (hit, state) ->
                val json = JSONObject().put("tool_slug", hit.slug).put("toolkit", ComposioOffers.key(state.slug))
                    .put("description", hit.description).put("input_schema", hit.schema)
                    .put("connected", state.connected)
                    .put("connection_status", state.connectionStatus).put("no_auth", state.noAuth)
                val bytes = json.toString().length + 1
                if (size + bytes <= 6_500) { rows.put(json); size += bytes }
            }
        return JSONObject().put("success", true).put("tools", rows)
    }

    companion object {
        const val ID = "composio"
        private val handoff = ComposioConnectionHandoff()
        val connection = handoff.connection
        fun clearConnection() = handoff.invalidate()
        private fun clearConnectionFor(toolkit: String) = handoff.clearFor(toolkit)
        fun takeConnection(expected: ComposioConnectionHandoff.Connection): String? = handoff.take(expected)

        private fun denied(code: String) = JSONObject().put("success", false).put(
            "error", JSONObject().put("code", code)).toString()
        private fun linkFailure(toolkit: String, code: String, failure: ComposioFailure? = null) =
            JSONObject(denied(code)).put("toolkit", toolkit).put("http_status", failure?.httpStatus)
                .put("diagnostic", failure?.diagnostic).put("retry_after_seconds", failure?.retryAfterSeconds)
                    .toString()

        /** Only verified status and fixed messages cross into chat; no raw provider text or OAuth URLs. */
        fun linkFailureNotice(output: String, arabic: Boolean): String? {
            val receipt = try { JSONObject(output) } catch (_: org.json.JSONException) { return null }
            if (receipt.opt("success") != false) return null
            val code = receipt.optJSONObject("error")?.optString("code") ?: return null
            if (code == "LINK_ALREADY_ATTEMPTED") return null
            val app = receipt.optString("toolkit").takeIf(ComposioClient::id) ?: "Composio"
            val status = receipt.optInt("http_status").takeIf { it in 400..599 }?.let { " (HTTP $it)" }.orEmpty()
            fun text(ar: String, en: String) = if (arabic) ar else latin(ar, en)
            val reason = when {
                receipt.optString("diagnostic") == "SESSION_CONFIG_UNCONFIRMED" ->
                    text("لم يؤكّد Composio أن إعدادات الجلسة آمنة. تحقّق من تحديث إيجل ثم اطلب الربط مجدداً.",
                         "Composio did not confirm a safe session. Check for an Eagle update before asking to connect again.")
                code == "LINK_SCOPE_CHANGED" ->
                    text("تغيّر إعداد كومبوزيو أثناء تجهيز الرابط. اطلب الربط مجدداً إن أردت.",
                    "Composio settings changed while preparing the link. Request it again if needed.")
                code == "AUTH" -> text("راجِع مفتاح Composio في الإعدادات؛ تعذّر التحقّق منه.",
                                       "Check your Composio key in Settings; authentication failed.")
                code == "NETWORK" -> text("تعذّر الاتصال بخدمة Composio. تحقّق من الإنترنت ثم اطلب الربط مجدداً.",
                                          "Could not reach Composio. Check your internet connection before asking to connect again.")
                code == "RATE_LIMIT" -> text("بلغت طلبات الربط حدّ Composio. انتظر قليلاً ثم اطلب الربط مجدداً.",
                                             "Composio rate-limited the connection request. Wait before asking again.")
                code == "TOOLKIT_UNAVAILABLE" ->
                    text("لم يعرض Composio التطبيق كخيار متاح للربط. تحقّق من تفعيله أو من وجود حساب مرتبط.",
                                                       "Composio did not list the app as connectable. Check if it is enabled or already connected.")
                code == "LINK_STATE_UNKNOWN" -> text("لم أتمكن من التحقق من حالة الربط، فلم أطلب رابطاً جديداً.",
                                                    "I could not verify the connection state, so I did not request a new link.")
                code == "NOT_FOUND" -> text(
                    "لم يجد Composio التطبيق أو جلسة الربط. تحقّق من التطبيق ثم اطلب الربط مجدداً.",
                                            "Composio could not find the app or session. Check the app before asking again.")
                code == "PERMISSION_DENIED" -> text("اطلب الربط في محادثة مفتوحة وأنت حاضر.",
                                                    "Request the connection in an attended chat.")
                status.isNotEmpty() -> text("رفض Composio طلب الربط. تحقّق من إعداد الربط لهذا التطبيق.",
                                             "Composio rejected the connection request. Check the app's connection settings.")
                else -> text("لم أحصل على رابط ربط صالح من Composio. اطلب الربط مجدداً إن استمرّ التعذّر.",
                             "Composio did not return a usable connection link. Ask to connect again if needed.")
            }
            return words(arabic, "تعذّر ربط %s: %s", app + status, reason)
        }

        /** Said by Eagle itself, not left to the model: the link ended, and nothing was read or done. */
        fun endedNotice(output: String, arabic: Boolean): String? {
            val receipt = try { JSONObject(output) } catch (_: org.json.JSONException) { return null }
            val app = receipt.optString("toolkit").takeIf(ComposioClient::id)?.let(::appName) ?: "Composio"
            return when (receipt.optJSONObject("error")?.optString("code")) {
                ComposioError.CONNECTION_EXPIRED.name ->
                    words(arabic, "انتهت صلاحية ربط %s، فلم أقرأ منه ولم أنفّذ فيه شيئاً. اطلب مني تجديد الربط.", app)
                ComposioError.CONNECTION_REVOKED.name ->
                    words(arabic, "سُحب إذن %s، فلم أقرأ منه ولم أنفّذ فيه شيئاً. اطلب مني ربطه من جديد إن أردت.", app)
                else -> null
            }
        }

        private fun appName(slug: String) = if (slug.equals("gmail", ignoreCase = true)) "Gmail" else slug

        fun statusNotice(output: String, arabic: Boolean): String? {
            val receipt = try { JSONObject(output) } catch (_: org.json.JSONException) { return null }
            if (receipt.opt("success") != true) return null
            val slug = receipt.optString("toolkit").takeIf(ComposioClient::id)
            val tools = receipt.optJSONArray("tools")
            if (slug != null && receipt.opt("status") == "pending_owner_connection" &&
                receipt.opt("connection_ready_in_settings") == true) {
                val app = appName(slug)
                return when (receipt.opt("connection_status")) {
                    ComposioLinkState.EXPIRED -> words(arabic, "انتهت صلاحية ربط %s. اضغط «اربط %s» لتجديده.", app, app)
                    ComposioLinkState.REVOKED -> words(arabic, "سُحب إذن %s. اضغط «اربط %s» لربطه من جديد.", app, app)
                    else -> words(arabic, "اضغط «اربط %s» لتكمل الربط.", app)
                }
            }
            if (slug != null && receipt.opt("connection_error_code") is String) {
                return linkFailureNotice(JSONObject().put("success", false).put("toolkit", slug)
                    .put("error", JSONObject().put("code", receipt.opt("connection_error_code"))).toString(), arabic)
            }
            if (slug != null && receipt.opt("connection_status") == "connected") {
                val app = appName(slug)
                return when {
                    tools?.length() == 0 -> words(arabic, "%s مرتبط، لكن بحث كومبوزيو لم يجد أداة مناسبة لهذا الطلب.",
                        app)
                    receipt.opt("status") == "already_connected" ->
                        words(arabic, "%s مرتبط بالفعل؛ لا حاجة إلى إعادة الربط.", app)
                    tools != null -> words(arabic, "%s مرتبط، وعثر كومبوزيو على أدوات له.", app)
                    else -> null
                }
            }
            if (slug != null || tools == null) return null
            val apps = (0 until tools.length()).mapNotNull { tools.optJSONObject(it) }
                .filter { it.opt("connection_status") == "connected" }
                .mapNotNull { it.optString("toolkit").takeIf(ComposioClient::id) }.distinct().map(::appName)
            return apps.takeIf { it.isNotEmpty() }?.joinToString("\n") {
                words(arabic, "%s مرتبط، وعثر كومبوزيو على أدوات له.", it)
            }
        }

    }
}

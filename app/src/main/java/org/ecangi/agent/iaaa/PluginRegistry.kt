package org.ecangi.agent.iaaa

import kotlinx.coroutines.CancellationException
import org.json.JSONObject

/**
 * Phase 1 plugin contract. Plugins are bundled and registered explicitly.
 * Dynamic code loading, reflection, and third-party package execution are not supported.
 */
interface BasePlugin {
    val id: String
    val definition: ToolDefinition
    val access: PluginAccess
    suspend fun execute(arguments: JSONObject): String
}

enum class PluginAccess {
    PUBLIC_READ,
    SENSITIVE_READ,
    DEVICE_WRITE,
    EXTERNAL_COMMUNICATION,
    FINANCIAL_OR_LEGAL
}

/**
 * No permission is inferred from a plugin's own description.
 * A sensitive plugin is ALWAYS gated; unknown plugins are not registered.
 */
class PluginRegistry(
    plugins: List<BasePlugin>,
    private val trustedAccess: Map<String, PluginAccess>,
    private val authorization: ToolAuthorization = DenyAllAuthorizations(),
    private val enabled: (String) -> Boolean = { true }
) {
    private val registered: Map<String, BasePlugin>

    init {
        require(plugins.size <= 32) { "Plugin registry capacity exceeded" }
        require(plugins.all {
            it.id.matches(Regex("[a-z][a-z0-9_]{1,63}")) &&
                it.definition.name == it.id
        }) { "Invalid plugin identity" }
        require(plugins.all { trustedAccess[it.id] == it.access }) {
            "Plugin access must be explicitly approved by host configuration"
        }
        registered = plugins.associateBy { it.id }
        require(registered.size == plugins.size) { "Duplicate plugin identity" }
    }

    fun definitions(): List<ToolDefinition> = registered.values.filter { enabled(it.id) }.map { it.definition }
    fun contains(name: String): Boolean = name in registered
    fun isPublicRead(name: String): Boolean = enabled(name) && trustedAccess[name] == PluginAccess.PUBLIC_READ

    suspend fun invoke(call: NativeToolCall): PluginResult {
        val plugin = registered[call.name]
            ?: return PluginResult(false, "PLUGIN_NOT_REGISTERED")
        if (!enabled(plugin.id)) return PluginResult(false, "PLUGIN_DISABLED")
        val arguments = try {
            require(call.arguments.length <= 16384)
            JSONObject(call.arguments)
        } catch (_: Exception) {
            return PluginResult(false, "INVALID_PLUGIN_ARGUMENTS")
        }
        if (trustedAccess[plugin.id] != PluginAccess.PUBLIC_READ) {
            val approved = try {
                authorization.approved(call, arguments)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            if (!approved) return PluginResult(false, "APPROVAL_REQUIRED_OR_DENIED")
        }
        if (!enabled(plugin.id)) return PluginResult(false, "PLUGIN_DISABLED")
        return try {
            PluginResult(true, plugin.execute(arguments).take(8192))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PluginResult(false, "PLUGIN_FAILED:${e.javaClass.simpleName}")
        }
    }
}

data class PluginResult(val success: Boolean, val output: String)


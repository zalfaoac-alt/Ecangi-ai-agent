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
    private val authorization: ToolAuthorization = DenyAllAuthorizations()
) {
    private val registered: Map<String, BasePlugin>

    init {
        require(plugins.size <= 32) { "Plugin registry capacity exceeded" }
        require(plugins.all {
            it.id.matches(Regex("[a-z][a-z0-9_]{1,63}")) &&
                it.definition.name == it.id
        }) { "Invalid plugin identity" }
        registered = plugins.associateBy { it.id }
        require(registered.size == plugins.size) { "Duplicate plugin identity" }
    }

    fun definitions(): List<ToolDefinition> = registered.values.map { it.definition }

    suspend fun invoke(call: NativeToolCall): PluginResult {
        val plugin = registered[call.name]
            ?: return PluginResult(false, "PLUGIN_NOT_REGISTERED")
        val arguments = try {
            require(call.arguments.length <= 16384)
            JSONObject(call.arguments)
        } catch (_: Exception) {
            return PluginResult(false, "INVALID_PLUGIN_ARGUMENTS")
        }
        if (plugin.access != PluginAccess.PUBLIC_READ) {
            val approved = try {
                authorization.approved(call, arguments)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            if (!approved) return PluginResult(false, "APPROVAL_REQUIRED_OR_DENIED")
        }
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

/** Adapts a bundled plugin to the existing orchestrator without bypassing its gate. */
class PluginNativeToolAdapter(
    private val plugin: BasePlugin,
    private val registry: PluginRegistry
) : NativeTool {
    override val definition: ToolDefinition get() = plugin.definition
    override suspend fun execute(arguments: JSONObject): String {
        val result = registry.invoke(
            NativeToolCall(java.util.UUID.randomUUID().toString(), plugin.id, arguments.toString())
        )
        if (!result.success) throw IllegalStateException(result.output)
        return result.output
    }
}

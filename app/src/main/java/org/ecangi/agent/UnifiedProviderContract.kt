package org.ecangi.agent

/**
 * Provider-neutral protocol vocabulary for Agent Execution Engine V2.
 * This contract deliberately has no HTTP, Android, credentials or tool-execution dependencies.
 * Adapters translate between this vocabulary and each provider's wire protocol.
 */
data class ProviderCapabilities(
    val nativeToolCalling: Boolean = false,
    val parallelToolCalls: Boolean = false,
    val vision: Boolean = false,
    val structuredOutput: Boolean = false,
    val streaming: Boolean = false,
    val reasoningMode: Boolean = false,
    val contextLimit: Int? = null
)

data class ProviderDescriptor(
    val providerId: String,
    val adapterVersion: String,
    val supportedModels: List<String>,
    val capabilities: ProviderCapabilities,
    val protocolVersion: Int = 1
)

enum class UnifiedRole { SYSTEM, DEVELOPER, USER, ASSISTANT, TOOL }
enum class UnifiedContentType { TEXT, IMAGE, VIDEO, AUDIO }
data class UnifiedContentPart(
    val type: UnifiedContentType,
    val text: String? = null,
    val mediaReference: String? = null,
    val mimeType: String? = null
)
data class UnifiedToolCall(
    val callId: String,
    val toolName: String,
    val argumentsJson: String,
    val schemaVersion: Int = 1
)
data class UnifiedMessage(
    val messageId: String,
    val role: UnifiedRole,
    val contentParts: List<UnifiedContentPart> = emptyList(),
    val toolCalls: List<UnifiedToolCall> = emptyList(),
    val toolCallId: String? = null,
    val timestampMillis: Long? = null
)
data class UnifiedToolDefinition(
    val name: String,
    val description: String,
    val parametersSchemaJson: String
)
enum class UnifiedToolChoice { AUTO, NONE, REQUIRED }
enum class UnifiedResponseMode { TEXT, JSON_OBJECT }
data class UnifiedGenerationOptions(
    val maxOutputTokens: Int? = null,
    val temperature: Double? = null
)
data class UnifiedRequest(
    val requestId: String,
    val taskId: String,
    val modelPreference: String? = null,
    val messages: List<UnifiedMessage>,
    val toolDefinitions: List<UnifiedToolDefinition> = emptyList(),
    val toolChoice: UnifiedToolChoice = UnifiedToolChoice.AUTO,
    val responseMode: UnifiedResponseMode = UnifiedResponseMode.TEXT,
    val generationOptions: UnifiedGenerationOptions = UnifiedGenerationOptions(),
    val timeoutMillis: Long? = null,
    val metadata: Map<String, String> = emptyMap()
)
enum class UnifiedFinishReason { COMPLETED, TOOL_CALLS, LENGTH_LIMIT, CONTENT_FILTERED, UNKNOWN }
data class UnifiedUsage(
    val inputTokens: Long? = null,
    val outputTokens: Long? = null
)
data class UnifiedResponse(
    val requestId: String,
    val providerId: String,
    val modelId: String,
    val message: UnifiedMessage,
    val finishReason: UnifiedFinishReason,
    val usage: UnifiedUsage? = null,
    val providerRequestId: String? = null,
    val warnings: List<String> = emptyList()
)
enum class UnifiedErrorCategory {
    AUTHENTICATION, RATE_LIMIT, NETWORK, TIMEOUT, CAPABILITY_UNAVAILABLE,
    INVALID_RESPONSE, PROVIDER_UNAVAILABLE, POLICY_REJECTED, UNKNOWN
}
data class UnifiedProviderError(
    val category: UnifiedErrorCategory,
    val providerCode: String? = null,
    val retryable: Boolean = false,
    val safeMessage: String,
    val requestId: String? = null,
    val retryAfterMillis: Long? = null
)

/** A provider adapter never executes a local tool or decides sovereign approvals. */
interface UnifiedProviderContract {
    val descriptor: ProviderDescriptor
    suspend fun complete(request: UnifiedRequest): UnifiedResponse
}

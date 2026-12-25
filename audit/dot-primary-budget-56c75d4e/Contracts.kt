package org.ecangi.agent.iaaa
import org.json.JSONArray
data class NativeToolCall(val id:String,val name:String,val arguments:String)
data class ModelTurn(val content:String?,val toolCalls:List<NativeToolCall> = emptyList(),val reasoningContent:String?=null,val finishReason:String?=null)
interface LLMProvider{ suspend fun complete(messages:JSONArray,tools:JSONArray,toolChoice:String):ModelTurn }
object ProviderFailure{open class Unavailable(val text:String):java.io.IOException(text)}

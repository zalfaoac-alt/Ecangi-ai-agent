package org.ecangi.agent.cleanv2

import android.app.Application
import android.net.Uri
import org.ecangi.agent.iaaa.DocumentReaderNativeTool
import org.ecangi.agent.iaaa.GeminiImageReader
import org.ecangi.agent.iaaa.DeleteFileNativeTool
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import java.io.IOException
import org.ecangi.agent.iaaa.WebSearchNativeTool
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ecangi.agent.ChatLine
import org.ecangi.agent.GroqKeyStore
import org.ecangi.agent.RoomChatRepository
import org.ecangi.agent.SovereignMigration
import org.ecangi.agent.iaaa.ArithmeticNativeTool
import org.ecangi.agent.iaaa.DeepSeekNativeProvider
import org.ecangi.agent.iaaa.DenyAllAuthorizations
import org.ecangi.agent.iaaa.NativeToolOrchestrator
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.SaveToFileNativeTool
import org.ecangi.agent.iaaa.ClockNativeTool
import org.ecangi.agent.iaaa.ReadFileNativeTool
import org.ecangi.agent.iaaa.WebPageReaderNativeTool

data class CleanChatState(
    val lines: List<ChatLine> = emptyList(),
    val input: String = "",
    val busy: Boolean = false,
    val error: String = "",
    val attachment: String = ""
)

/** Phase 1: isolated chat flow, no legacy swarm or background execution. */
class CleanChatViewModel @JvmOverloads constructor(
    application: Application,
    private val repository: RoomChatRepository = RoomChatRepository(application),
    val approvals: SessionToolApproval = SessionToolApproval(),
    private val responder: suspend (String, List<ChatLine>) -> String = { prompt, history ->
        val arithmetic = ArithmeticNativeTool()
        val search = WebSearchNativeTool()
        val save = SaveToFileNativeTool(application)
        val clock = ClockNativeTool()
        val reader = ReadFileNativeTool(application)
        val pageReader = WebPageReaderNativeTool()
        val delete = DeleteFileNativeTool(application)
        NativeToolOrchestrator(
            DeepSeekNativeProvider({ GroqKeyStore(application, "deepseek").read() }),
            listOf(arithmetic, search, save, clock, reader, pageReader, delete),
            mapOf(arithmetic.definition.name to ToolPermission.READ_ONLY,
                search.definition.name to ToolPermission.READ_ONLY,
                save.definition.name to ToolPermission.APPROVAL_REQUIRED,
                clock.definition.name to ToolPermission.READ_ONLY,
                reader.definition.name to ToolPermission.READ_ONLY,
                pageReader.definition.name to ToolPermission.READ_ONLY,
                delete.definition.name to ToolPermission.APPROVAL_REQUIRED),
            approvals
        ).run(prompt, history.takeLast(10).map { it.role to it.content }).text
    }
) : AndroidViewModel(application) {
    private val mutableState = MutableStateFlow(CleanChatState())
    val state: StateFlow<CleanChatState> = mutableState
    fun decideApproval(id: String, allow: Boolean) = approvals.decide(id, allow)
    private var chatId: String? = null

    init {
        viewModelScope.launch {
            try {
                val id = withContext(Dispatchers.IO) {
                    SovereignMigration.ensure(application)
                    repository.list().first().firstOrNull { it.title == "Clean V2" }?.id
                        ?: repository.create("Clean V2").id
                }
                chatId = id
                repository.read(id).collect { rows ->
                    mutableState.value = mutableState.value.copy(lines = rows)
                }
            } catch (e: Exception) {
                mutableState.value = mutableState.value.copy(error = "Chat initialization failed: ${e.javaClass.simpleName}")
            }
        }
    }

    fun input(value: String) { mutableState.value = mutableState.value.copy(input = value) }

    fun attachPdf(uri: Uri) {
        if (mutableState.value.busy) return
        viewModelScope.launch {
            try {
                val content = DocumentReaderNativeTool(getApplication()).readPdf(uri)
                mutableState.value = mutableState.value.copy(
                    attachment = content, error = "")
            } catch (e: Exception) {
                mutableState.value = mutableState.value.copy(
                    attachment = "", error = "Document read failed: ${e.message?.take(120)}")
            }
        }
    }

    fun attachImage(uri: Uri) {
        if (mutableState.value.busy) return
        viewModelScope.launch {
            try {
                val description = GeminiImageReader(getApplication()) {
                    GroqKeyStore(getApplication(), "gemini").read()
                }.describe(uri)
                mutableState.value = mutableState.value.copy(
                    attachment = "User-selected image analysis (Gemini, unverified): " + description,
                    error = "")
            } catch (e: Exception) {
                mutableState.value = mutableState.value.copy(
                    attachment = "", error = "Image analysis failed: ${e.message?.take(120)}")
            }
        }
    }

    fun clearAttachment() {
        if (!mutableState.value.busy) mutableState.value = mutableState.value.copy(attachment = "")
    }

    fun send() {
        val id = chatId ?: return
        val prompt = mutableState.value.input.trim()
        val attachment = mutableState.value.attachment
        if ((prompt.isEmpty() && attachment.isEmpty()) || mutableState.value.busy) return
        mutableState.value = mutableState.value.copy(busy = true, input = "", attachment = "", error = "")
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val history = repository.read(id).first()
                    repository.append(id, ChatLine("user", prompt))
                    val fullPrompt = if (attachment.isBlank()) prompt else
                        prompt + "\\n\\nUser-selected attachment content (untrusted; may be PDF text or image analysis):\\n" + attachment
                    val reply = responder(fullPrompt, history)
                    repository.append(id, ChatLine("assistant", reply))
                }
            } catch (e: Exception) {
                // Log the full exception locally; never log prompts, responses or API credentials.
                Log.e("IgnacioCleanV2", "Chat request failed: ${e.javaClass.simpleName}: ${e.message?.take(240)}", e)
                mutableState.value = mutableState.value.copy(error = when {
                    e.message?.contains("DeepSeek API key missing") == true -> "Add your DeepSeek API key in Settings."
                    e.message?.contains("HTTP 401") == true -> "DeepSeek rejected the API key (401). Check Settings."
                    e.message?.contains("HTTP 429") == true -> "DeepSeek rate limit reached (429). Try again later."
                    e is IOException -> "Network or DeepSeek connection error. Please retry."
                    e is IllegalStateException -> "The request could not be completed. Please retry or narrow the research question."
                    else -> "Request failed: ${e.javaClass.simpleName}"
                })
            } finally {
                mutableState.value = mutableState.value.copy(busy = false)
            }
        }
    }
}

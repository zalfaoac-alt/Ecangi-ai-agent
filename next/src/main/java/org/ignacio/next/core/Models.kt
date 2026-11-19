package org.ignacio.next.core

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class Provider(val publicName: String, val endpoint: String, val model: String) {
    DEEPSEEK("DeepSeek", "https://api.deepseek.com/chat/completions", "deepseek-flash"),
    OPENROUTER_FREE("OpenRouter Free",
        "https://openrouter.ai/api/v1/chat/completions", "openrouter/free");

    fun supportsDeepReasoning() = this == DEEPSEEK
}
enum class WorkMode { REPLY_NOW, BACKGROUND }
enum class TaskStatus { QUEUED, RUNNING, COMPLETED, FAILED, NEEDS_APPROVAL, CANCELLED }
enum class ReceiptStatus { VERIFIED, EXECUTED_UNVERIFIED, NOT_EXECUTED, NEEDS_APPROVAL }
data class Message(val id: String, val role: String, val text: String, val timestamp: Long) {
    fun json(): JSONObject = JSONObject().put("id", id).put("role", role)
        .put("text", text).put("timestamp", timestamp)
    companion object {
        fun from(obj: JSONObject) = Message(obj.getString("id"), obj.getString("role"),
            obj.getString("text"), obj.getLong("timestamp"))
        fun make(role: String, text: String) = Message(UUID.randomUUID().toString(),
            role, text, System.currentTimeMillis())
    }
}
data class Conversation(val id: String, val title: String, val updated: Long,
                        val messages: List<Message>) {
    fun json(): JSONObject = JSONObject().put("id", id).put("title", title)
        .put("updated", updated)
        .put("messages", JSONArray().also { array -> messages.forEach { array.put(it.json()) } })
    companion object {
        fun from(obj: JSONObject): Conversation {
            val array = obj.getJSONArray("messages")
            return Conversation(obj.getString("id"), obj.getString("title"),
                obj.getLong("updated"), (0 until array.length()).map {
                    Message.from(array.getJSONObject(it)) })
        }
        fun new(title: String = "New conversation") = Conversation(UUID.randomUUID().toString(),
            title, System.currentTimeMillis(), emptyList())
    }
}
data class StoredTask(val id: String, val chatId: String, val prompt: String,
                      val mode: WorkMode, val state: TaskStatus, val detail: String,
                      val updated: Long) {
    fun json(): JSONObject = JSONObject().put("id", id).put("chatId", chatId)
        .put("prompt", prompt).put("mode", mode.name).put("state", state.name)
        .put("detail", detail).put("updated", updated)
    companion object {
        fun from(obj: JSONObject) = StoredTask(obj.getString("id"), obj.getString("chatId"),
            obj.getString("prompt"), WorkMode.valueOf(obj.getString("mode")),
            TaskStatus.valueOf(obj.getString("state")), obj.getString("detail"),
            obj.getLong("updated"))
        fun make(chatId: String, prompt: String, mode: WorkMode) =
            StoredTask(UUID.randomUUID().toString(), chatId, prompt, mode,
                TaskStatus.QUEUED, "", System.currentTimeMillis())
    }
}
data class ApprovalRequest(val id: String, val taskId: String, val chatId: String, val packageName: String,
    val action: String, val target: String, val description: String, val created: Long) {
    fun json(): JSONObject = JSONObject().put("id", id).put("taskId", taskId)
        .put("chatId", chatId).put("package", packageName).put("action", action).put("target", target)
        .put("description", description).put("created", created)
    companion object {
        fun from(x: JSONObject) = ApprovalRequest(x.getString("id"), x.getString("taskId"),
            x.getString("chatId"),
            x.getString("package"), x.getString("action"), x.getString("target"),
            x.getString("description"), x.getLong("created"))
        fun new(taskId: String, chatId: String, pkg: String, action: String, target: String,
            description: String) = ApprovalRequest(UUID.randomUUID().toString(), taskId,
                chatId, pkg, action, target, description, System.currentTimeMillis())
    }
}
data class UserConfig(val provider: Provider, val deepSeekKey: String,
                      val openRouterKey: String, val deepReasoning: Boolean) {
    fun selectedKey() = if (provider == Provider.DEEPSEEK) deepSeekKey else openRouterKey
    fun json() = JSONObject().put("provider", provider.name)
        .put("deepSeekKey", deepSeekKey).put("openRouterKey", openRouterKey)
        .put("deepReasoning", deepReasoning)
    companion object {
        val DEFAULT = UserConfig(Provider.DEEPSEEK, "", "", true)
        fun from(obj: JSONObject) = UserConfig(
            Provider.valueOf(obj.optString("provider", "DEEPSEEK")),
            obj.optString("deepSeekKey"), obj.optString("openRouterKey"),
            obj.optBoolean("deepReasoning", true))
    }
}
data class Snapshot(val conversations: List<Conversation>, val tasks: List<StoredTask>,
                    val approvals: List<ApprovalRequest>, val config: UserConfig) {
    fun json() = JSONObject().put("schema", 1)
        .put("conversations", JSONArray().also { a ->
            conversations.forEach { a.put(it.json()) } })
        .put("tasks", JSONArray().also { a -> tasks.forEach { a.put(it.json()) } })
        .put("approvals", JSONArray().also { a -> approvals.forEach { a.put(it.json()) } })
        .put("config", config.json())
    companion object {
        val DEFAULT = Snapshot(emptyList(), emptyList(), emptyList(), UserConfig.DEFAULT)
        fun from(obj: JSONObject): Snapshot {
            require(obj.getInt("schema") == 1) { "Unsupported encrypted data version" }
            fun <T> read(name: String, make: (JSONObject) -> T): List<T> {
                val array = obj.getJSONArray(name)
                return (0 until array.length()).map { make(array.getJSONObject(it)) }
            }
            return Snapshot(
                read("conversations", Conversation::from),
                read("tasks", StoredTask::from),
                read("approvals", ApprovalRequest::from),
                UserConfig.from(obj.getJSONObject("config")))
        }
    }
}

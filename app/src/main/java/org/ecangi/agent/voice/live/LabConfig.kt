package org.ecangi.agent.voice.live

import org.json.JSONObject

internal data class LabConfig(val project: String, val appId: String, val apiKey: String, val sender: String) {
    companion object {
        const val PACKAGE = "org.ecangi.voicelab"
        const val PROJECT = "eagle-voice-lab"
        fun parse(raw: String): LabConfig {
            require(raw.length in 1..65536)
            val root = JSONObject(raw.trimStart('\uFEFF', ' ', '\r', '\n', '\t'))
            val info = root.getJSONObject("project_info")
            val project = info.getString("project_id")
            val sender = info.getString("project_number")
            require(project == PROJECT && sender.matches(Regex("[0-9]+")))
            val clients = root.getJSONArray("client")
            val matching = (0 until clients.length()).map { clients.getJSONObject(it) }.filter {
                it.getJSONObject("client_info").optJSONObject("android_client_info")?.optString("package_name") == PACKAGE
            }
            require(matching.size == 1)
            val client = matching.single()
            val appId = client.getJSONObject("client_info").getString("mobilesdk_app_id")
            val key = client.getJSONArray("api_key").getJSONObject(0).getString("current_key")
            require(appId.startsWith("1:$sender:android:") && key.isNotBlank())
            return LabConfig(project, appId, key, sender)
        }
    }
    override fun toString() = "LabConfig(redacted)"
}

package org.ecangi.agent.iaaa.apps

import org.json.JSONObject

object AppToolResult {
    enum class Code { PERMISSION_DENIED, MODULE_DISABLED, INVALID_ARGUMENT, NOT_FOUND, CONFLICT, UNSUPPORTED, CANCELLED, UNAVAILABLE }
    fun ok(data: JSONObject): String = JSONObject().put("ok", true).put("data", data).toString()
    fun error(code: Code, message: String): String = JSONObject().put("ok", false)
        .put("error", JSONObject().put("code", code.name).put("message", message)).toString()
}

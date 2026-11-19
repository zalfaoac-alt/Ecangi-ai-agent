package org.ignacio.next.gmail

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class GmailResult(val success: Boolean, val message: String, val email: String = "")
data class GmailHeader(val id: String, val from: String, val subject: String, val date: String)

/** Read-only Gmail OAuth token in process memory. No outbound mail tools. */
class GmailBridge {
    private val http = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS).callTimeout(40, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false).build()
    @Volatile private var token = ""
    @Volatile private var expiry = 0L
    @Volatile private var verifiedEmail = ""
    val connected: Boolean get() = token.isNotBlank() &&
        System.currentTimeMillis() < expiry && verifiedEmail.isNotBlank()
    val email: String get() = if (connected) verifiedEmail else ""

    fun disconnect() {
        token = ""
        expiry = 0L
        verifiedEmail = ""
    }

    private fun get(bearer: String, path: String): JSONObject {
        require(path.startsWith("https://gmail.googleapis.com/gmail/v1/users/me/"))
        http.newCall(Request.Builder().url(path)
            .header("Authorization", "Bearer ${bearer}").get().build()).execute().use {
            check(it.isSuccessful) { "GMAIL_HTTP_${it.code}" }
            val response = it.body?.string().orEmpty()
            check(response.length <= 750000) { "Gmail response too large" }
            return JSONObject(response)
        }
    }

    suspend fun verifyOAuth(accessToken: String): GmailResult = withContext(Dispatchers.IO) {
        disconnect()
        if (accessToken.isBlank() || accessToken.length > 8192) {
            return@withContext GmailResult(false,
                "Google authorization did not provide a valid token")
        }
        try {
            val profile = get(accessToken,
                "https://gmail.googleapis.com/gmail/v1/users/me/profile")
            val address = profile.optString("emailAddress")
            check(address.matches(Regex("[^\\s@]{1,100}@[^\\s@]{1,180}"))) {
                "Gmail API did not verify account address"
            }
            token = accessToken
            expiry = System.currentTimeMillis() + 45 * 60_000L
            verifiedEmail = address
            GmailResult(true, "Read-only Gmail profile verified", address)
        } catch (e: Exception) {
            disconnect()
            GmailResult(false, "OAuth returned, but Gmail profile check failed: " +
                e.message.orEmpty().take(160))
        }
    }

    suspend fun recent(limit: Int = 10): Result<List<GmailHeader>> =
        withContext(Dispatchers.IO) {
            if (!connected) return@withContext Result.failure(
                IllegalStateException("Gmail connection not verified"))
            try {
                val savedToken = token
                val count = limit.coerceIn(1, 20)
                val index = get(savedToken,
                    "https://gmail.googleapis.com/gmail/v1/users/me/messages?maxResults=${count}")
                    .optJSONArray("messages")
                    ?: return@withContext Result.success(emptyList())
                val result = mutableListOf<GmailHeader>()
                for (i in 0 until minOf(index.length(), count)) {
                    val id = index.optJSONObject(i)?.optString("id").orEmpty()
                    if (!id.matches(Regex("[A-Za-z0-9_-]{6,80}"))) continue
                    val metadata = get(savedToken,
                        "https://gmail.googleapis.com/gmail/v1/users/me/messages/${id}" +
                            "?format=metadata&metadataHeaders=From&metadataHeaders=Subject" +
                            "&metadataHeaders=Date")
                    val array = metadata.optJSONObject("payload")?.optJSONArray("headers")
                    val values = mutableMapOf<String, String>()
                    if (array != null) for (j in 0 until array.length()) {
                        val h = array.optJSONObject(j) ?: continue
                        values[h.optString("name").lowercase()] =
                            h.optString("value").take(350)
                    }
                    result.add(GmailHeader(id, values["from"].orEmpty(),
                        values["subject"].orEmpty(), values["date"].orEmpty()))
                }
                Result.success(result)
            } catch (e: Exception) { Result.failure(e) }
        }
}

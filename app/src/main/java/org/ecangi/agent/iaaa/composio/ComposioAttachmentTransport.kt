package org.ecangi.agent.iaaa.composio

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/** Storage links come only from the reviewed provider response. No API key, redirects or model-supplied URL. */
internal object ComposioAttachmentTransport {
    fun signedStorageUrl(value: String): HttpUrl {
        val url = value.takeIf { it.length <= STORAGE_URL_MAX_CHARS }?.toHttpUrlOrNull()
            ?: attachmentFail("ATTACHMENT_STORAGE_URL_INVALID")
        if (!plainHttps(url) || !s3Host.matches(url.host) || !signed(url))
            attachmentFail("ATTACHMENT_STORAGE_URL_INVALID")
        return url
    }

    private val s3Host = Regex("(?i)(?:[a-z0-9.-]+\\.)?s3(?:[.-][a-z0-9-]+)*\\.amazonaws\\.com")

    private fun plainHttps(url: HttpUrl): Boolean = url.isHttps && url.port == HTTPS_PORT &&
        url.username.isEmpty() && url.password.isEmpty()

    private fun signed(url: HttpUrl): Boolean = !url.queryParameter("X-Amz-Signature").isNullOrBlank() &&
        !url.queryParameter("X-Amz-Credential").isNullOrBlank()

    /** Progress and spend hooks the caller supplies for the auxiliary read. */
    class Scope(val active: () -> Unit, val charge: (JSONObject?) -> Unit)

    /** The auxiliary message read stays in the approved account and session, with no paid or mutation downgrade. */
    fun resolve(client: ComposioClient, review: ComposioClient.Reviewed, account: String,
                request: GmailAttachmentRequest, scope: Scope): GmailAttachmentRequest.Part {
        scope.active()
        val read = client.review(GmailReadSummary.MESSAGE_SLUG, allowSessionChanges = false)
        if (!safeMessageRead(read, review, account)) attachmentFail("ATTACHMENT_MESSAGE_REVIEW_UNSAFE")
        scope.active()
        val result = try {
            client.execute(read, account, JSONObject().put("message_id", request.messageId).put("format", "full"),
                allowSessionChanges = false).also { scope.charge(it.charge) }
        } catch (e: ComposioFailure) {
            scope.charge(e.charge)
            attachmentFail("ATTACHMENT_MESSAGE_FETCH_FAILED")
        }
        return request.select(result.data ?: attachmentFail("ATTACHMENT_METADATA_UNAVAILABLE"))
    }

    private fun safeMessageRead(read: ComposioClient.Reviewed, review: ComposioClient.Reviewed,
                                account: String): Boolean = read.toolkit == "gmail" &&
        read.session == review.session && read.tier == ComposioGate.Tier.READ_ONLY &&
        !read.showsChargeWarning && read.accounts.any { it.id == account }

    fun stage(http: OkHttpClient, response: JSONObject, file: GmailAttachmentFiles.Snapshot): JSONObject {
        val key = (response.opt("key") as? String)?.takeIf {
            it.length in 1..UPLOAD_KEY_MAX_CHARS && it.none(Char::isISOControl) && !it.contains("://")
        } ?: attachmentFail("ATTACHMENT_UPLOAD_REFERENCE_INVALID")
        val rawUrl = (response.opt("new_presigned_url") as? String) ?: (response.opt("newPresignedUrl") as? String)
            ?: attachmentFail("ATTACHMENT_UPLOAD_URL_UNAVAILABLE")
        val request = Request.Builder().url(signedStorageUrl(rawUrl))
            .put(file.bytes.toRequestBody(file.mime.toMediaType())).build()
        http.newCall(request).execute().use {
            if (!it.isSuccessful) attachmentFail("ATTACHMENT_UPLOAD_FAILED")
        }
        return JSONObject().put("name", file.name).put("mimetype", file.mime).put("s3key", key)
    }

    fun download(http: OkHttpClient, result: JSONObject?, part: GmailAttachmentRequest.Part): ByteArray {
        val data = result ?: attachmentFail("ATTACHMENT_DATA_UNAVAILABLE")
        val value = data.optJSONObject("data") ?: data
        val file = value.optJSONObject("file")
            ?: return GmailAttachmentRequest.decode(
                value.opt("data") as? String ?: attachmentFail("ATTACHMENT_DATA_UNAVAILABLE"), part.size)
        val returnedName = file.opt("name") as? String
        if (returnedName != null && returnedName != part.filename) attachmentFail("ATTACHMENT_FILENAME_MISMATCH")
        val rawUrl = (file.opt("s3url") as? String) ?: (file.opt("download_url") as? String)
            ?: (file.opt("downloadUrl") as? String) ?: attachmentFail("ATTACHMENT_DOWNLOAD_URL_UNAVAILABLE")
        val request = Request.Builder().url(signedStorageUrl(rawUrl)).get().build()
        return http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) attachmentFail("ATTACHMENT_DOWNLOAD_FAILED")
            readBounded(response.body ?: attachmentFail("ATTACHMENT_DATA_UNAVAILABLE"), part)
        }
    }

    private fun readBounded(body: okhttp3.ResponseBody, part: GmailAttachmentRequest.Part): ByteArray {
        if (body.contentLength() >= 0 && body.contentLength() != part.size.toLong())
            attachmentFail("ATTACHMENT_SIZE_MISMATCH")
        val bytes = body.byteStream().use { GmailAttachmentFiles.bounded(it, part.size) }
        if (bytes.size != part.size) {
            bytes.fill(0)
            attachmentFail("ATTACHMENT_SIZE_MISMATCH")
        }
        return bytes
    }
}

private const val STORAGE_URL_MAX_CHARS = 8192
private const val HTTPS_PORT = 443
private const val UPLOAD_KEY_MAX_CHARS = 2048

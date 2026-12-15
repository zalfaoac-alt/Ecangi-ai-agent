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
        val url = value.takeIf { it.length <= 8192 }?.toHttpUrlOrNull()
            ?: throw GmailAttachmentFailure("ATTACHMENT_STORAGE_URL_INVALID")
        val s3 = Regex("(?i)(?:[a-z0-9.-]+\\.)?s3(?:[.-][a-z0-9-]+)*\\.amazonaws\\.com")
        if (!url.isHttps || url.port != 443 || url.username.isNotEmpty() || url.password.isNotEmpty() ||
            !s3.matches(url.host) || url.queryParameter("X-Amz-Signature").isNullOrBlank() ||
            url.queryParameter("X-Amz-Credential").isNullOrBlank())
            throw GmailAttachmentFailure("ATTACHMENT_STORAGE_URL_INVALID")
        return url
    }

    /** The auxiliary message read stays in the approved account and session, with no paid or mutation downgrade. */
    fun resolve(client: ComposioClient, review: ComposioClient.Reviewed, account: String,
                request: GmailAttachmentRequest, active: () -> Unit, charge: (JSONObject?) -> Unit): GmailAttachmentRequest.Part {
        active()
        val read = client.review(GmailReadSummary.MESSAGE_SLUG, allowSessionChanges = false)
        if (read.toolkit != "gmail" || read.session != review.session || read.tier != ComposioGate.Tier.READ_ONLY ||
            read.showsChargeWarning || read.accounts.none { it.id == account })
            throw GmailAttachmentFailure("ATTACHMENT_MESSAGE_REVIEW_UNSAFE")
        active()
        val result = try {
            client.execute(read, account, JSONObject().put("message_id", request.messageId).put("format", "full"),
                allowSessionChanges = false).also { charge(it.charge) }
        } catch (e: ComposioFailure) {
            charge(e.charge)
            throw GmailAttachmentFailure("ATTACHMENT_MESSAGE_FETCH_FAILED")
        }
        return request.select(result.data ?: throw GmailAttachmentFailure("ATTACHMENT_METADATA_UNAVAILABLE"))
    }

    fun stage(http: OkHttpClient, response: JSONObject, file: GmailAttachmentFiles.Snapshot): JSONObject {
        val key = (response.opt("key") as? String)?.takeIf {
            it.length in 1..2048 && it.none(Char::isISOControl) && !it.contains("://")
        } ?: throw GmailAttachmentFailure("ATTACHMENT_UPLOAD_REFERENCE_INVALID")
        val rawUrl = (response.opt("new_presigned_url") as? String) ?: (response.opt("newPresignedUrl") as? String)
            ?: throw GmailAttachmentFailure("ATTACHMENT_UPLOAD_URL_UNAVAILABLE")
        val request = Request.Builder().url(signedStorageUrl(rawUrl))
            .put(file.bytes.toRequestBody(file.mime.toMediaType())).build()
        http.newCall(request).execute().use {
            if (!it.isSuccessful) throw GmailAttachmentFailure("ATTACHMENT_UPLOAD_FAILED")
        }
        return JSONObject().put("name", file.name).put("mimetype", file.mime).put("s3key", key)
    }

    fun download(http: OkHttpClient, result: JSONObject?, part: GmailAttachmentRequest.Part): ByteArray {
        val data = result ?: throw GmailAttachmentFailure("ATTACHMENT_DATA_UNAVAILABLE")
        val value = data.optJSONObject("data") ?: data
        val file = value.optJSONObject("file")
        if (file == null) {
            val encoded = value.opt("data") as? String ?: throw GmailAttachmentFailure("ATTACHMENT_DATA_UNAVAILABLE")
            return GmailAttachmentRequest.decode(encoded, part.size)
        }
        val returnedName = file.opt("name") as? String
        if (returnedName != null && returnedName != part.filename)
            throw GmailAttachmentFailure("ATTACHMENT_FILENAME_MISMATCH")
        val rawUrl = (file.opt("s3url") as? String) ?: (file.opt("download_url") as? String)
            ?: (file.opt("downloadUrl") as? String) ?: throw GmailAttachmentFailure("ATTACHMENT_DOWNLOAD_URL_UNAVAILABLE")
        val request = Request.Builder().url(signedStorageUrl(rawUrl)).get().build()
        return http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw GmailAttachmentFailure("ATTACHMENT_DOWNLOAD_FAILED")
            val body = response.body ?: throw GmailAttachmentFailure("ATTACHMENT_DATA_UNAVAILABLE")
            if (body.contentLength() >= 0 && body.contentLength() != part.size.toLong())
                throw GmailAttachmentFailure("ATTACHMENT_SIZE_MISMATCH")
            val bytes = body.byteStream().use { GmailAttachmentFiles.bounded(it, part.size) }
            if (bytes.size != part.size) {
                bytes.fill(0)
                throw GmailAttachmentFailure("ATTACHMENT_SIZE_MISMATCH")
            }
            bytes
        }
    }
}

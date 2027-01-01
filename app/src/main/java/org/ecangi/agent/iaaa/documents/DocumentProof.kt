package org.ecangi.agent.iaaa.documents

import org.ecangi.agent.iaaa.execution.StepVerifier
import org.ecangi.agent.iaaa.execution.StepVerifier.Status
import org.json.JSONObject

/** Machine-readable proof of the published file. Human-readable check descriptions are not a proof protocol. */
internal object DocumentProof {
    private const val SCHEMA = "document-published-readback-v1"

    data class Proof(val name: String, val bytes: Long, val format: String,
                     val readBack: Boolean, val contentVerified: Boolean)

    fun receipt(result: DocumentFiles.Receipt): JSONObject {
        val name = result.file.substringAfterLast('/')
        return JSONObject().put("receipt", SCHEMA).put("saved", true)
            .put("file", result.file).put("filename", name)
            .put("format", name.substringAfterLast('.')).put("bytes", result.bytes)
            .put("readBack", result.readBack).put("sha256", result.sha256)
            .put("verified", result.contentVerified).put("content_verified", result.contentVerified)
            .also { if (!result.sourceKept) it.put("version_and_draft", "not saved; tell the owner that Eagle cannot say later which version it is or whether it is a draft") }
    }

    fun parse(json: JSONObject?): Proof? {
        if (json == null || json.opt("receipt") != SCHEMA || json.opt("saved") != true ||
            json.has("error") || json.opt("ok") == false) return null
        val name = json.opt("filename") as? String ?: return null
        if (name.length !in 1..85 || name == "." || name.contains("..") ||
            name.any { it.isISOControl() || it == '/' || it == '\\' || it == '[' || it == ']' ||
                Character.getType(it) == Character.FORMAT.toInt() }) return null
        if (json.opt("file") != "created/$name") return null
        val format = json.opt("format") as? String ?: return null
        if ((DocumentFormat.from(format)?.extension != format && format !in PictureCopy.ENDINGS) || name.substringAfterLast('.') != format) return null
        val bytes = when (val n = json.opt("bytes")) {
            is Int -> n.toLong()
            is Long -> n
            else -> return null
        }
        if (bytes !in 1..20L * 1024 * 1024) return null
        val readBack = json.opt("readBack") as? Boolean ?: return null
        val content = json.opt("content_verified") as? Boolean ?: return null
        if (json.opt("verified") != content || (content && (!readBack || format == "pdf"))) return null
        val digest = json.opt("sha256") as? String ?: return null
        if (digest.length != 64 || digest.any { it !in "0123456789abcdef" }) return null
        return Proof(name, bytes, format, readBack, content)
    }

    fun verdict(json: JSONObject?, expectedFormat: String? = null): StepVerifier.Verdict {
        if (json == null || json.opt("saved") != true || json.has("error") || json.opt("ok") == false)
            return StepVerifier.Verdict(Status.FAILED, "document not confirmed saved")
        if (json.opt("receipt") != SCHEMA && json.opt("verified") != true)
            return StepVerifier.Verdict(Status.FAILED, "document verification failed")
        val proof = parse(json) ?: return StepVerifier.Verdict(Status.UNCONFIRMED, "no usable published document receipt")
        if (expectedFormat != null && expectedFormat != proof.format)
            return StepVerifier.Verdict(Status.UNCONFIRMED, "document format differs from request")
        if (!proof.readBack) return StepVerifier.Verdict(Status.PARTIAL, "document saved; published bytes not confirmed")
        if (!proof.contentVerified) return StepVerifier.Verdict(Status.UNCONFIRMED, "document structure reopened; content not verified")
        return StepVerifier.Verdict(Status.VERIFIED, "published document bytes and content verified")
    }
}

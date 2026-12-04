package org.ecangi.agent.iaaa.execution

import org.json.JSONObject
import org.json.JSONTokener
import java.math.BigDecimal
import java.security.MessageDigest

/** Closed checks for persisted task steps. A tool receipt and the requested step check must both hold. */
internal object StepCheckPolicy {
    const val ARITHMETIC = "arithmetic_result"
    const val SEARCH = "results found"
    const val SAVE = "file saved"
    private val expectedResult = Regex("""arithmetic\.result=(-?(?:0|[1-9]\d*)(?:\.\d+)?(?:[eE][+-]?\d{1,3})?)""")
    private val textFilename = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,79}\\.txt")
    enum class Result { MATCH, UNSUPPORTED, UNPROVEN }

    fun evaluate(step: ExecutionStore.Step, output: String): Result {
        val check = step.check.trim()
        val predicate: (JSONObject) -> Boolean = when (step.tool) {
            "arithmetic" -> {
                val expected = if (check == ARITHMETIC) null else
                    expectedResult.matchEntire(check.takeIf { it.length <= 64 } ?: "")?.groupValues?.get(1)
                        ?.toBigDecimalOrNull() ?: return Result.UNSUPPORTED
                { receipt -> arithmetic(step.args, receipt, expected) }
            }
            "web_search" -> {
                if (check != SEARCH && check != "has results") return Result.UNSUPPORTED
                { receipt -> receipt.optJSONArray("results")?.let { rows ->
                    (0 until rows.length()).any { i ->
                        val url = rows.optJSONObject(i)?.opt("url") as? String
                        url?.startsWith("https://", ignoreCase = true) == true ||
                            url?.startsWith("http://", ignoreCase = true) == true
                    }
                } == true }
            }
            "save_to_file" -> {
                if (check != SAVE && check != "file exists") return Result.UNSUPPORTED
                { receipt -> savedText(step.args, receipt) }
            }
            ResearchStep.TOOL -> {
                if (check != ResearchTasks.CHECK) return Result.UNSUPPORTED
                ::quotedResearch
            }
            else -> return Result.UNSUPPORTED
        }
        val receipt = completeObject(output) ?: return Result.UNPROVEN
        return if (!receipt.has("error") && receipt.opt("ok") != false && receipt.optString("status") != "error" &&
            predicate(receipt)) Result.MATCH else Result.UNPROVEN
    }

    private fun completeObject(raw: String): JSONObject? {
        if (raw.indexOf(0.toChar()) >= 0) return null
        val tokener = JSONTokener(raw)
        return runCatching { (tokener.nextValue() as? JSONObject)?.takeIf { tokener.nextClean() == 0.toChar() } }.getOrNull()
    }

    private fun number(value: Any?): Double? =
        (value as? Number)?.toDouble()?.takeIf { it.isFinite() }
            ?: (value as? String)?.toDoubleOrNull()?.takeIf { it.isFinite() }

    private fun arithmetic(rawArgs: String, receipt: JSONObject, expected: BigDecimal?): Boolean {
        val args = completeObject(rawArgs) ?: return false
        if (args.length() != 3) return false
        val a = number(args.opt("a")) ?: return false
        val b = number(args.opt("b")) ?: return false
        val actual = number(receipt.opt("result")) ?: return false
        val computed = when (args.optString("operation")) {
            "add" -> a + b
            "subtract" -> a - b
            "multiply" -> a * b
            "divide" -> if (b != 0.0) a / b else return false
            else -> return false
        }
        val actualDecimal = receipt.opt("result")?.toString()?.toBigDecimalOrNull() ?: return false
        return computed.isFinite() && computed == actual &&
            actualDecimal.compareTo(BigDecimal.valueOf(computed)) == 0 &&
            (expected == null || expected.compareTo(actualDecimal) == 0)
    }

    private fun savedText(rawArgs: String, receipt: JSONObject): Boolean {
        val args = completeObject(rawArgs) ?: return false
        val requestedFilename = args.opt("filename") as? String ?: return false
        val content = args.opt("content") as? String ?: return false
        if (args.length() != 2 || !textFilename.matches(requestedFilename) || content.isEmpty()) return false
        val bytes = content.toByteArray(Charsets.UTF_8)
        return receipt.opt("filename") == requestedFilename && receipt.opt("saved") == true &&
            receipt.opt("readBack") == true && receipt.opt("content_verified") == true &&
            receipt.opt("verification") == "content" && receipt.optLong("bytes") == bytes.size.toLong() &&
            receipt.opt("sha256") == MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }

    private fun quotedResearch(receipt: JSONObject): Boolean {
        val rows = receipt.optJSONArray("citations") ?: return false
        if (rows.length() == 0 || receipt.opt("discarded").let { it !is Number || it.toDouble() != 0.0 }) return false
        return (0 until rows.length()).all { i ->
            val row = rows.optJSONObject(i) ?: return@all false
            val quote = row.opt("quote") as? String
            val source = row.opt("sourceId") as? String
            return@all !quote.isNullOrBlank() && row.opt("text") == quote && !source.isNullOrBlank()
        }
    }
}

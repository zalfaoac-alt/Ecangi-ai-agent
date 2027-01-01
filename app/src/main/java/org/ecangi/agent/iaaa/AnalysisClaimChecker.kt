package org.ecangi.agent.iaaa

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.math.BigDecimal
import java.math.MathContext

/** Checks evidence dependencies in one answer; no page text is stored or fetched here. */
class AnalysisClaimChecker(private val sourceChecker: SourceSupportChecker = SourceSupportChecker()) {
    data class Verdict(
        val type: String, val text: String, val supported: Boolean,
        val reason: String? = null, val quote: String? = null,
        val sourceId: String? = null, val basis: List<Int> = emptyList(),
        val expression: String? = null, val result: Double? = null
    )

    fun verify(items: JSONArray, sources: Map<String, String>): List<Verdict> {
        val objects = (0 until items.length()).map {
            items.optJSONObject(it) ?: throw JSONException("Object required")
        }
        // Facts may appear anywhere in this answer; calculated values require earlier calcs.
        val facts = objects.map { obj ->
            if ((if (obj.has("type")) obj.optString("type") else "fact") == "fact")
                fact(obj, sources) else null
        }
        val prelim = mutableListOf<Verdict>()
        objects.forEachIndexed { index, obj ->
            prelim += when (val type = if (obj.has("type")) obj.optString("type") else "fact") {
                "fact" -> facts[index]!!
                "calc" -> calc(obj, facts.filterNotNull() + prelim)
                "analysis" -> analysisShape(obj)
                else -> throw JSONException("Unsupported type: $type")
            }
        }
        return prelim.mapIndexed { index, row ->
            if (row.type != "analysis") row else verifyAnalysis(row, index, prelim)
        }
    }

    private fun exactKeys(obj: JSONObject, vararg names: String) {
        if (obj.length() != names.size || names.any { !obj.has(it) })
            throw JSONException("Unexpected fields")
    }

    private fun fact(obj: JSONObject, sources: Map<String, String>): Verdict {
        if (obj.has("type")) exactKeys(obj, "type", "text", "quote", "sourceId")
        else exactKeys(obj, "text", "quote", "sourceId")
        val text = obj.get("text") as? String ?: throw JSONException("text must be string")
        if (text.isBlank()) throw JSONException("Blank fact")
        val quote = when (val value = obj.get("quote")) {
            JSONObject.NULL -> null
            is String -> value
            else -> throw JSONException("Bad quote")
        }
        val id = when (val value = obj.get("sourceId")) {
            JSONObject.NULL -> null
            is String -> value
            else -> throw JSONException("Bad sourceId")
        }
        val reason = when {
            selfVerificationClaim(text) -> "unverified_claim"
            quote.isNullOrBlank() -> "missing_quote"
            id.isNullOrBlank() -> "missing_source_id"
            !AnswerSourceFlow.UUID_PATTERN.matches(id) || !sources.containsKey(id) -> "unknown_source"
            // Explicitly typed facts obey the new byte-for-byte contract.
            obj.has("type") && text != quote -> "text_not_quote"
            // Legacy normalization is permitted, but no additional claim may acquire the quote's authority.
            !(sourceChecker.textContainsQuote(text, quote) && sourceChecker.textContainsQuote(quote, text)) &&
                !(sourceChecker.textContainsQuote(text.replace('ة', 'ه'), quote.replace('ة', 'ه')) &&
                    sourceChecker.textContainsQuote(quote.replace('ة', 'ه'), text.replace('ة', 'ه'))) ->
                    "text_not_quote"
            else -> null
        }
        if (reason != null) return Verdict("fact", text, false, reason)
        val result = sourceChecker.checkLiteralQuote(id!!, quote!!, sources)
        val there = result.status == "SUPPORTED"
        return when {
            there && clipped(quote, sources[id]) -> Verdict("fact", text, false, "quote_clipped")
            there -> Verdict("fact", text, true, quote = result.quote, sourceId = result.sourceId)
            else -> Verdict("fact", text, false, result.reason)
        }
    }

    /** The words are there, but the page's sentence says more than was quoted: a condition may have been left out. */
    private fun clipped(quote: String, page: String?): Boolean {
        val context = page?.let { sourceChecker.sentenceContext(it, quote) } ?: return true
        if (!context.complete) return true
        val whole = context.text
        fun quoted(all: String) = sourceChecker.textContainsQuote(quote, all.trimEnd('.', ' '))
        // A label before the words ("Report: …") changes nothing in them.
        return !quoted(whole) && !quoted(whole.substringAfter(": "))
    }

    private fun calc(obj: JSONObject, available: List<Verdict>): Verdict {
        exactKeys(obj, "type", "expression", "result")
        val expression = obj.get("expression") as? String ?: throw JSONException("Bad expression")
        val numeric = obj.get("result") as? Number ?: throw JSONException("Bad result")
        val result = numeric.toDouble()
        val arithmetic = Arithmetic(expression)
        val recomputed = try { arithmetic.calculate() } catch (_: Exception) { null }
        val claimed = numeric.toString().toBigDecimalOrNull()
        // A relative tolerance on a large total can silently certify a large absolute error.
        // Integer results require exact equality, and nonintegers use only the stated absolute tolerance.
        // The published numeric representation must retain the supplied decimal rather than round it silently.
        val matches = matchesCalculation(result, recomputed, claimed)
        val approved = available.filter { it.supported }.flatMap { row ->
            when (row.type) {
                "fact" -> numbersInQuote(row.quote.orEmpty())
                "calc" -> numberTokens(plainResult(row.result!!))
                else -> emptyList()
            }
        }.toSet() + setOf("100", "1000")
        val operandsSupported = matches && arithmetic.operands.all { it in approved }
        val reason = when {
            !matches -> "calc_mismatch"
            !operandsSupported -> "calc_unsupported_operand"
            else -> null
        }
        return Verdict("calc", "$expression = $numeric", reason == null,
            reason = reason, expression = expression, result = result)
    }

    private fun matchesCalculation(result: Double, recomputed: BigDecimal?, claimed: BigDecimal?): Boolean =
        result.isFinite() && recomputed != null && claimed != null && BigDecimal.valueOf(result).compareTo(claimed) == 0 &&
            if (recomputed.stripTrailingZeros().scale() <= 0) claimed.compareTo(recomputed) == 0
            else claimed.subtract(recomputed).abs() <= BigDecimal("0.000000001")

    private fun analysisShape(obj: JSONObject): Verdict {
        exactKeys(obj, "type", "text", "basis")
        val text = obj.get("text") as? String ?: throw JSONException("Bad analysis text")
        if (text.isBlank()) throw JSONException("Blank analysis")
        val array = obj.get("basis") as? JSONArray ?: throw JSONException("Bad basis")
        val indices = (0 until array.length()).map { at ->
            val number = array.get(at)
            if (number !is Int || number < 0) throw JSONException("Basis index is not an integer")
            number
        }
        return Verdict("analysis", text, false, basis = indices)
    }

    private fun verifyAnalysis(row: Verdict, position: Int, all: List<Verdict>): Verdict {
        val basis = row.basis.mapNotNull { all.getOrNull(it) }
        val reason = when {
            row.basis.isEmpty() || basis.size != row.basis.size ||
                row.basis.any { it == position || it >= all.size } ||
                basis.any { it.type == "analysis" || !it.supported } -> "analysis_unsupported_basis"
            selfVerificationClaim(row.text) -> "unverified_claim"
            isComparison(row.text) && basis.filter { it.type == "fact" }
                .mapNotNull { it.sourceId }.distinct().size < 2 ->
                    "analysis_single_source_comparison"
            !numbersInBasis(row.text, basis) -> "number_not_in_basis"
            else -> null
        }
        return row.copy(supported = reason == null, reason = reason)
    }

    private fun numbersInBasis(text: String, basis: List<Verdict>): Boolean {
        val approved = basis.flatMap { row ->
            if (row.type == "fact") numbersInQuote(row.quote.orEmpty())
            else numberTokens(row.result?.let(::plainResult).orEmpty())
        }.toSet()
        return numberTokens(text).all { it in approved }
    }

    companion object {
        private val COMPARISON = Regex(
            "(?iu)(بينما|مقارنة|يختلف|يتفق|تتفق|يتفقان|تتفقان|اتفاق|" +
                "تختلف|يختلفان|تختلفان|اختلاف|يتشابه|تتشابه|تشابه|تتباين|يتباين|تباين|أكثر\\s+من|أقل\\s+من|" +
                "أكبر|أصغر|أعلى|أدنى|أكثر|أقل|يفوق|تفوق|مقابل|في حين|على عكس|بخلاف|" +
                "\\b(?:compared|whereas|more than|less than|unlike|higher|lower|greater|fewer)\\b)"
        )
        private val SELF_CHECK = Regex(
            "(?iu)(تحققت|تحققنا|راجعت|راجعنا|اطلعت|فحصت|قمنا بالتحقق|\\b(?:i|we) (?:verified|checked|reviewed)\\b)"
        )
        private val NUMBERS = Regex(
            "[+-]?(?:[\\p{Nd}]{1,3}(?:[,٬][\\p{Nd}]{3})+|[\\p{Nd}]+)" +
                "(?:[.,٫][\\p{Nd}]+)?(?:[/⁄][\\p{Nd}]+(?:[.,٫][\\p{Nd}]+)?)?\\s*[%٪]?"
        )
        private val GROUPED = Regex("[0-9]{1,3}(?:[,٬][0-9]{3})+(?:[.٫][0-9]+)?")

        // Bracketed citation markers do not supply numeric evidence.
        private val INLINE_CITATION = Regex("\\[[^]\\r\\n]+]")
        fun numbersInQuote(text: String): List<String> =
            numberTokens(INLINE_CITATION.replace(text, ""))

        fun selfVerificationClaim(text: String) = SELF_CHECK.containsMatchIn(text)
        fun isComparison(text: String) = COMPARISON.containsMatchIn(text)
        fun numberTokens(text: String): List<String> = NUMBERS.findAll(text).mapNotNull {
            canonicalNumber(it.value)
        }.toList()

        private fun plainResult(value: Double): String =
            BigDecimal.valueOf(value).stripTrailingZeros().toPlainString()

        private fun canonicalNumber(raw: String): String? = try {
            val ascii = buildString {
                for (c in raw.trim().removeSuffix("%").removeSuffix("٪").trimEnd())
                    append(when {
                        Character.digit(c, 10) in 0..9 -> Character.digit(c, 10).toString()
                        c == '⁄' -> "/"
                        else -> c.toString()
                    })
            }
            val normalized = ascii.split('/').map { part ->
                (if (GROUPED.matches(part)) part.replace(",", "").replace("٬", "")
                 else part.replace("٬", "").replace(",", ".")).replace('٫', '.')
            }
            val value = if (normalized.size == 2) BigDecimal(normalized[0]).divide(
                BigDecimal(normalized[1]), MathContext.DECIMAL64)
            else BigDecimal(normalized.single())
            value.stripTrailingZeros().toPlainString()
        } catch (_: Exception) { null }
    }

    /** Basic arithmetic grammar, using exactly the four operations of ArithmeticNativeTool. */
    private class Arithmetic(private val source: String) {
        private var position = 0
        val operands = mutableListOf<String>()
        private fun skip() { while (position < source.length && source[position].isWhitespace()) position++ }
        private fun consume(c: Char): Boolean {
            skip()
            if (position < source.length && source[position] == c) { position++; return true }
            return false
        }
        fun calculate(): BigDecimal {
            val value = sum()
            skip()
            require(position == source.length && value.toDouble().isFinite())
            return value
        }
        private fun sum(): BigDecimal {
            var value = term()
            while (true) value = when {
                consume('+') -> operate("add", value, term())
                consume('-') -> operate("subtract", value, term())
                else -> return value
            }
        }
        private fun term(): BigDecimal {
            var value = factor()
            while (true) value = when {
                consume('*') || consume('×') -> operate("multiply", value, factor())
                consume('/') || consume('÷') -> operate("divide", value, factor())
                else -> return value
            }
        }
        private fun factor(): BigDecimal {
            skip()
            var sign = 1
            while (true) {
                when {
                    consume('+') -> Unit
                    consume('-') -> sign = -sign
                    else -> break
                }
            }
            if (consume('(')) { val value = sum(); require(consume(')')); return if (sign < 0) value.negate() else value }
            skip()
            val start = position
            while (position < source.length && (source[position].isDigit() ||
                    source[position] in charArrayOf('.', ',', '٬', '٫'))) position++
            require(position > start)
            val token = (if (sign < 0) "-" else "") + source.substring(start, position)
            val normalized = canonicalNumber(token) ?: error("Invalid number")
            operands += normalized
            return BigDecimal(normalized).also { require(it.toDouble().isFinite()) }
        }
        private fun operate(op: String, a: BigDecimal, b: BigDecimal): BigDecimal {
            val result = when (op) {
                "add" -> a.add(b)
                "subtract" -> a.subtract(b)
                "multiply" -> a.multiply(b)
                "divide" -> { require(b.signum() != 0); a.divide(b, MathContext.DECIMAL128) }
                else -> error("Unsupported operation")
            }
            require(result.toDouble().isFinite())
            return result
        }
    }
}

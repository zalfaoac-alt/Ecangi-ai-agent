package org.ecangi.agent.iaaa

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnalysisClaimCheckerTest {
    private val a = "123e4567-e89b-12d3-a456-426614174000"
    private val b = "123e4567-e89b-12d3-a456-426614174001"
    private val first = "The first source estimates an increase of 500 units."
    private val second = "The second source estimates a decrease of 450 units."
    private val sources = mapOf(a to first, b to second)
    private val flow = AnswerSourceFlow()
    private fun fact(id: String, quote: String) = JSONObject()
        .put("type", "fact").put("text", quote).put("quote", quote).put("sourceId", id)
    private fun legacy(id: String, quote: String) = JSONObject()
        .put("text", quote).put("quote", quote).put("sourceId", id)
    private fun calc(expression: String, result: Number) = JSONObject()
        .put("type", "calc").put("expression", expression).put("result", result)
    private fun analysis(text: String, vararg basis: Int) = JSONObject()
        .put("type", "analysis").put("text", text)
        .put("basis", JSONArray().also { a -> basis.forEach { a.put(it) } })
    private fun check(vararg objs: JSONObject, evidence: Map<String, String> = sources) =
        flow.verifyClaims(JSONArray().also { a -> objs.forEach { a.put(it) } }.toString(), evidence)

    @Test fun comparisonSupportedByTwoDistinctSourcesIsAccepted() {
        val lines = check(fact(a, first), fact(b, second),
            analysis("بينما الأول 500، الثاني 450؛ توجد نتائج مختلفة.", 0, 1)).lines!!
        assertEquals(AnswerSourceFlow.Status.SUPPORTED, lines[2].status)
        assertEquals("analysis", lines[2].type)
        assertEquals(listOf(0, 1), lines[2].basis)
    }
    @Test fun comparisonFromSingleSourceIsRejected() {
        val lines = check(fact(a, first),
            analysis("مقارنة تظهر 500 وحدة.", 0)).lines!!
        assertEquals("analysis_single_source_comparison", lines[1].reason)
    }
    @Test fun comparisonWithTwoFactsSharingOneSourceIsRejected() {
        val lines = check(fact(a, first), fact(a, first),
            analysis("أكثر من 500 وحدة وفق التقريرين.", 0, 1)).lines!!
        assertEquals("analysis_single_source_comparison", lines[2].reason)
    }
    @Test fun missingBasisIsRejected() {
        assertEquals("analysis_unsupported_basis",
            check(fact(a, first), analysis("قد تكون القراءة دقيقة.")).lines!![1].reason)
    }
    @Test fun missingOrOutOfRangeBasisIsRejected() {
        assertEquals("analysis_unsupported_basis",
            check(fact(a, first), analysis("استنتاج من دليل مفقود.", 4)).lines!![1].reason)
    }
    @Test fun analysisCannotUseAnotherAnalysisAsBasis() {
        val lines = check(fact(a, first), analysis("يوجد دليل أولي.", 0),
            analysis("استنتاج ثانٍ.", 1)).lines!!
        assertEquals(AnswerSourceFlow.Status.SUPPORTED, lines[1].status)
        assertEquals("analysis_unsupported_basis", lines[2].reason)
    }
    @Test fun unsupportedFactInvalidatesDependentAnalysis() {
        val unsupported = JSONObject().put("type", "fact").put("text", "Unsupported claim.")
            .put("quote", JSONObject.NULL).put("sourceId", JSONObject.NULL)
        val lines = check(fact(a, first), unsupported, analysis("A limited conclusion.", 0, 1)).lines!!
        assertEquals("missing_quote", lines[1].reason)
        assertEquals("analysis_unsupported_basis", lines[2].reason)
    }
    @Test fun unknownSourceInBasisRejectsAnalysis() {
        val lines = check(fact(a, first), fact(b, second), analysis("An observation.", 1),
            evidence = mapOf(a to first)).lines!!
        assertEquals("unknown_source", lines[1].reason)
        assertEquals("analysis_unsupported_basis", lines[2].reason)
    }
    @Test fun analysisNumberNotInBasisIsRejected() {
        assertEquals("number_not_in_basis",
            check(fact(a, first), analysis("التقدير هو 999 وحدة.", 0)).lines!![1].reason)
    }
    @Test fun arabicIndicDigitsMatchLatinNumbers() {
        val lines = check(fact(a, first), analysis("القيمة ٥٠٠ واردة في المصدر.", 0)).lines!!
        assertEquals(AnswerSourceFlow.Status.SUPPORTED, lines[1].status)
    }
    @Test fun decimalAndFractionNumbersAreNormalized() {
        val q = "The observed ratio was 0.5 in the research report."
        val lines = check(fact(a, q), analysis("النسبة 1/2 مدعومة بالبيانات.", 0),
            evidence = mapOf(a to q)).lines!!
        assertEquals(AnswerSourceFlow.Status.SUPPORTED, lines[1].status)
    }
    @Test fun percentInTwoWritingSystemsMatches() {
        val q = "The report recorded 50% of samples as positive."
        val lines = check(fact(a, q), analysis("النسبة ٥٠٪ واردة في النتيجة.", 0),
            evidence = mapOf(a to q)).lines!!
        assertEquals(AnswerSourceFlow.Status.SUPPORTED, lines[1].status)
    }
    @Test fun correctCalcIsAcceptedAndNotDisplayedSeparately() {
        val evidence = "The record lists 12 units, 8 batches, and 35 returned items."
        val result = check(fact(a, evidence), calc("12 * 8 - 35", 61),
            analysis("الحساب يساوي 61.", 1), evidence = mapOf(a to evidence))
        assertEquals(AnswerSourceFlow.Status.SUPPORTED, result.lines!![1].status)
        assertEquals(AnswerSourceFlow.Status.SUPPORTED, result.lines!![2].status)
        assertFalse(result.displayText.contains("12 * 8 - 35"))
        assertTrue(result.displayText.contains("الحساب يساوي 61"))
    }
    @Test fun incorrectCalcIsRejected() {
        assertEquals("calc_mismatch", check(calc("12 * 8", 100)).lines!![0].reason)
    }
    @Test fun divisionByZeroCalcIsRejected() {
        assertEquals("calc_mismatch", check(calc("3 / 0", 0)).lines!![0].reason)
    }
    @Test fun invalidCalcInvalidatesDependentAnalysis() {
        val lines = check(calc("6 / 2", 4), analysis("النتيجة 4 غير مؤكدة.", 0)).lines!!
        assertEquals("calc_mismatch", lines[0].reason)
        assertEquals("analysis_unsupported_basis", lines[1].reason)
    }
    @Test fun selfVerificationInAnalysisIsRejected() {
        assertEquals("unverified_claim",
            check(fact(a, first), analysis("تحققت من المصدر ووجدت 500.", 0)).lines!![1].reason)
    }
    @Test fun selfVerificationInFactIsRejected() {
        val phrase = "راجعت المصدر شخصياً ووجدت تأكيداً رسمياً لهذه النتيجة."
        val lines = check(fact(a, phrase), evidence = mapOf(a to phrase)).lines!!
        assertEquals("unverified_claim", lines[0].reason)
    }
    @Test fun legacyThreeKeyFactRemainsSupported() {
        val result = check(legacy(a, first))
        assertEquals(AnswerSourceFlow.Status.SUPPORTED, result.lines!!.single().status)
    }
    @Test fun typedFactMustMatchQuoteByteForByte() {
        val row = fact(a, first).put("text", "Summary: $first")
        val result = check(row)
        assertNull(result.lines)
        assertEquals("تعذّر التحقق من الإجابة (السبب: text_not_quote)", result.displayText)
    }
    @Test fun analysisCannotReferToItsOwnIndex() {
        assertEquals("analysis_unsupported_basis",
            check(analysis("An unsupported conclusion.", 0)).lines!![0].reason)
    }
    @Test fun newFailureReasonTriggersOneRetryOnly() = runBlocking {
        var calls = 0
        val initial = JSONArray().put(fact(a, first))
            .put(analysis("رقم 999 غير مدعوم.", 0)).toString()
        val updated = JSONArray().put(fact(a, first))
            .put(analysis("رقم 500 مدعوم.", 0)).toString()
        val result = flow.verifyWithSingleRetry(initial, sources, retry = { reason ->
            calls++
            assertEquals("number_not_in_basis", reason)
            updated
        })
        assertEquals(1, calls)
        assertEquals(1, result.retries)
        assertEquals(AnswerSourceFlow.Status.SUPPORTED, result.result.lines!![1].status)
    }
    @Test fun failedRetryDoesNotTriggerThirdAttempt() = runBlocking {
        var calls = 0
        val invalid = JSONArray().put(calc("1 + 1", 3)).toString()
        val result = flow.verifyWithSingleRetry(invalid, emptyMap(), retry = {
            assertEquals("calc_mismatch", it)
            calls++
            invalid
        })
        assertEquals(1, calls)
        assertEquals(1, result.retries)
        assertEquals("calc_mismatch", result.result.lines!!.single().reason)
    }
    @Test fun groupedThousandsAreOneNumberAndNeverTwenty() {
        assertEquals(listOf("20000"), AnalysisClaimChecker.numberTokens("20,000"))
        val q = "The validated statement records 20,000 total units in inventory."
        val rows = check(fact(a, q), analysis("العدد الإجمالي 20000.", 0),
            analysis("العدد الإجمالي 20.", 0), evidence = mapOf(a to q)).lines!!
        assertEquals(AnswerSourceFlow.Status.SUPPORTED, rows[1].status)
        assertEquals("number_not_in_basis", rows[2].reason)
    }
    @Test fun multipleGroupedThousandsAreOneToken() {
        assertEquals(listOf("1234567"), AnalysisClaimChecker.numberTokens("1,234,567"))
        val q = "The validated total includes 1,234,567 units across all regions."
        assertEquals(AnswerSourceFlow.Status.SUPPORTED,
            check(fact(a, q), analysis("الإجمالي 1234567 وحدة.", 0),
                evidence = mapOf(a to q)).lines!![1].status)
    }
    @Test fun arabicIndicThousandsMatchLatin() {
        assertEquals(listOf("20000"), AnalysisClaimChecker.numberTokens("٢٠٬٠٠٠"))
        val q = "وصل إجمالي السلع الموثقة إلى ٢٠٬٠٠٠ وحدة هذا العام."
        assertEquals(AnswerSourceFlow.Status.SUPPORTED,
            check(fact(a, q), analysis("المجموع هو 20000.", 0),
                evidence = mapOf(a to q)).lines!![1].status)
    }
    @Test fun commaDecimalAndArabicDecimalRemainDecimal() {
        assertEquals(listOf("0.7"), AnalysisClaimChecker.numberTokens("0,7"))
        assertEquals(listOf("0.7"), AnalysisClaimChecker.numberTokens("٠٫٧"))
        val q = "The audited rate was 0,7 across the measured sample in this survey."
        assertEquals(AnswerSourceFlow.Status.SUPPORTED,
            check(fact(a, q), analysis("القيمة 0.7.", 0),
                evidence = mapOf(a to q)).lines!![1].status)
    }
    @Test fun percentagesAllowSpaceAndKeepTheSameNumericValue() {
        val q = "The official survey measured 50 % among all verified participants."
        val rows = check(fact(a, q), analysis("العينة بنسبة 50%.", 0),
            analysis("العدد 50.", 0), evidence = mapOf(a to q)).lines!!
        assertEquals(AnswerSourceFlow.Status.SUPPORTED, rows[1].status)
        assertEquals(AnswerSourceFlow.Status.SUPPORTED, rows[2].status)
        assertEquals(listOf("50"), AnalysisClaimChecker.numberTokens("50 ٪"))
    }
    @Test fun comparisonKeywordsAllRequireTwoDistinctSources() {
        val words = listOf("أكبر", "أصغر", "أعلى", "أدنى", "أكثر", "أقل", "يفوق",
            "تفوق", "مقابل", "في حين", "على عكس", "بخلاف", "higher", "lower",
            "greater", "fewer")
        words.forEach { word ->
            val lines = check(fact(a, first), analysis("$word 500 وحدة.", 0)).lines!!
            assertEquals(word, "analysis_single_source_comparison", lines[1].reason)
        }
    }
    @Test fun supportedFactOperandsCanAppearAfterCalc() {
        val q = "The validated counts are 12 items and 8 batches in the inventory."
        val lines = check(calc("12 * 8", 96), fact(a, q),
            analysis("النتيجة 96.", 0), evidence = mapOf(a to q)).lines!!
        assertEquals(AnswerSourceFlow.Status.SUPPORTED, lines[0].status)
        assertEquals(AnswerSourceFlow.Status.SUPPORTED, lines[2].status)
    }
    @Test fun inventedOperandsRejectCorrectCalculationAndItsAnalysis() {
        val lines = check(fact(a, first), calc("12 * 8", 96),
            analysis("النتيجة 96 غير مدعومة.", 1)).lines!!
        assertEquals("calc_unsupported_operand", lines[1].reason)
        assertEquals("analysis_unsupported_basis", lines[2].reason)
    }
    @Test fun supportedPriorCalcCanSupplyTheNextOperand() {
        val q = "The verified report includes 12 units and 8 batches in total."
        val lines = check(fact(a, q), calc("12 * 8", 96),
            calc("96 * 100", 9600), analysis("الحساب 9600.", 2),
            evidence = mapOf(a to q)).lines!!
        assertEquals(AnswerSourceFlow.Status.SUPPORTED, lines[2].status)
        assertEquals(AnswerSourceFlow.Status.SUPPORTED, lines[3].status)
    }
    @Test fun unsupportedPriorCalcCannotSupplyNextOperand() {
        val lines = check(calc("12 * 8", 96), calc("96 * 100", 9600),
            analysis("النتيجة 9600.", 1)).lines!!
        assertEquals("calc_unsupported_operand", lines[0].reason)
        assertEquals("calc_unsupported_operand", lines[1].reason)
        assertEquals("analysis_unsupported_basis", lines[2].reason)
    }
    @Test fun calculatedLargeResultIsPlainDecimalInAnalysis() {
        val q = "The source gives a verified amount of 110000 units in the ledger."
        val lines = check(fact(a, q), calc("110000 * 100", 11000000),
            analysis("النتيجة 11000000.", 1), evidence = mapOf(a to q)).lines!!
        assertEquals(AnswerSourceFlow.Status.SUPPORTED, lines[1].status)
        assertEquals(AnswerSourceFlow.Status.SUPPORTED, lines[2].status)
        assertEquals("11000000", AnalysisClaimChecker.numberTokens("11000000").single())
    }
    @Test fun thousandConstantAndGroupedOperandAreAccepted() {
        val q = "The recorded amount is 20,000 items according to the signed survey."
        val lines = check(fact(a, q), calc("20,000 * 1000", 20000000),
            analysis("النتيجة 20000000.", 1), evidence = mapOf(a to q)).lines!!
        assertEquals(AnswerSourceFlow.Status.SUPPORTED, lines[1].status)
        assertEquals(AnswerSourceFlow.Status.SUPPORTED, lines[2].status)
    }
    @Test fun signedOperandsAreMatchedAsSignedLiterals() {
        val q = "The reported changes were -5 items and 8 new items in the log."
        val lines = check(fact(a, q), calc("-5 + 8", 3),
            analysis("الحاصل 3.", 1), evidence = mapOf(a to q)).lines!!
        assertEquals(AnswerSourceFlow.Status.SUPPORTED, lines[1].status)
        assertEquals(AnswerSourceFlow.Status.SUPPORTED, lines[2].status)
    }
    @Test fun unsupportedFactCannotSupplyCalcOperand() {
        val q = "The verified report records 12 items and 8 batches."
        val bad = fact(a, q).put("sourceId", "123e4567-e89b-12d3-a456-426614174099")
        val rows = check(bad, calc("12 * 8", 96), analysis("النتيجة 96.", 1),
            evidence = mapOf(a to q)).lines!!
        assertEquals("unknown_source", rows[0].reason)
        assertEquals("calc_unsupported_operand", rows[1].reason)
        assertEquals("analysis_unsupported_basis", rows[2].reason)
    }


    @Test fun feminineAgreementFromSingleSourceRejectsComparison() {
        val lines = check(fact(a, first), fact(a, first),
            analysis("تتفق الصفحتان على التقدير 500.", 0, 1)).lines!!
        assertEquals("analysis_single_source_comparison", lines[2].reason)
    }

    @Test fun addedArabicComparisonConjugationsAllRequireIndependentSources() {
        val forms = listOf("تتفق", "يتفقان", "تتفقان", "اتفاق", "تختلف", "يختلفان",
            "تختلفان", "اختلاف", "يتشابه", "تتشابه", "تشابه", "تتباين", "يتباين", "تباين")
        forms.forEach { form ->
            val result = check(fact(a, first), analysis("$form الصفحتان عند 500.", 0)).lines!!
            assertEquals(form, "analysis_single_source_comparison", result[1].reason)
        }
    }

    @Test fun squareBracketCitationNumbersDoNotBecomeNumericEvidence() {
        val q = "The research note [2] identifies significant changes in climate trends."
        val lines = check(fact(a, q), analysis("القيمة 2 موجودة في المصدر.", 0),
            evidence = mapOf(a to q)).lines!!
        assertEquals("number_not_in_basis", lines[1].reason)
        assertTrue(AnalysisClaimChecker.numbersInQuote("See [2] and [39] and [أ] here.").isEmpty())
    }

    @Test fun legitimateNumberOutsideCitationStillQualifies() {
        val q = "The validated paper [39] reports 500 measured units in the sample."
        val lines = check(fact(a, q), analysis("المجموع 500 وحدة.", 0),
            analysis("المجموع 39 وحدة.", 0), evidence = mapOf(a to q)).lines!!
        assertEquals(AnswerSourceFlow.Status.SUPPORTED, lines[1].status)
        assertEquals("number_not_in_basis", lines[2].reason)
    }
}

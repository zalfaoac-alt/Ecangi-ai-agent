import unittest
from pathlib import Path

from requirement_evidence import problems, tests_in


class RequirementEvidenceTest(unittest.TestCase):
    HERE = {"DraftTest": {"a.DraftTest": {"kept", "other"}}}
    KEPT = ("a.DraftTest", "kept")
    OTHER = ("a.DraftTest", "other")

    def judge(self, name, cases, allowed=()):
        return problems({name: ["CHT-01"]}, self.HERE, {"PhoneTest": {"a.PhoneTest": set()}}, cases, allowed)

    def test_a_named_test_that_passed_is_evidence(self):
        self.assertEqual(([], 1), self.judge("DraftTest.kept", {self.KEPT: "passed", self.OTHER: "failures"}))
        self.assertEqual(([], 1), self.judge("DraftTest.kept", {("a.DraftTest", "kept[2]"): "passed"}))

    def test_a_missing_skipped_or_failed_test_is_none(self):
        self.assertTrue(self.judge("DraftTest.kept", {self.OTHER: "passed"})[0])
        self.assertTrue(self.judge("DraftTest.kept", {self.KEPT: "skipped"})[0])
        self.assertTrue(self.judge("DraftTest.kept", {self.KEPT: "skipped"}, {self.KEPT})[0])
        self.assertTrue(self.judge("DraftTest.kept", {self.KEPT: "failures"})[0])

    def test_a_whole_class_must_have_run_with_nothing_switched_off(self):
        self.assertEqual([], self.judge("DraftTest", {self.KEPT: "passed", self.OTHER: "passed"})[0])
        self.assertTrue(self.judge("DraftTest", {})[0])
        self.assertTrue(self.judge("DraftTest", {self.KEPT: "passed", self.OTHER: "skipped"})[0])
        self.assertEqual([], self.judge("DraftTest", {self.KEPT: "passed", self.OTHER: "skipped"}, {self.OTHER})[0])

    def test_one_test_of_a_class_left_out_of_the_run_is_named(self):
        wrong = self.judge("DraftTest", {self.KEPT: "passed"})[0]
        self.assertEqual(1, len(wrong))
        self.assertIn("a.DraftTest.other: did not run", wrong[0])

    def test_a_class_stands_for_the_tests_written_in_it(self):
        source = """package a
class First { @Test fun one() {} }
@SdkSuppress(minSdkVersion = 30)
class Sample {
    @org.junit.Ignore("later (soon)") @Test fun off() {}
    @Test
    // @Test fun note() {}
    fun `in words`() { val s = "@Test fun text() {}" }
    @SdkSuppress(maxSdkVersion = 28) @Test fun old() {}
    fun helper() {}
}"""
        self.assertEqual({"a.First": {"one"}, "a.Sample": {"off", "in words", "old"}}, tests_in(source))
        self.assertEqual({"off", "in words"}, tests_in(source, 34)["a.Sample"])
        self.assertEqual(set(), tests_in(source, 26)["a.Sample"])

    def test_a_class_of_the_same_name_elsewhere_is_no_evidence(self):
        self.assertTrue(self.judge("DraftTest", {("b.DraftTest", "kept"): "passed"})[0])

    def test_an_old_report_cannot_prove_a_named_method_not_in_the_current_source(self):
        self.assertTrue(self.judge("DraftTest.deleted", {("a.DraftTest", "deleted"): "passed"})[0])

    def test_raw_string_ending_in_literal_quote_does_not_hide_following_tests(self):
        # The original CP49 source has raw JSON strings ending with a literal quote.
        # The old lexer silently hid the first two genuine @Test methods.
        path = Path(__file__).resolve().parents[2] / "app/src/test/java/org/ecangi/agent/iaaa/cognitive/LessonCorrectionsTest.kt"
        actual = tests_in(path.read_text(encoding="utf-8"))["org.ecangi.agent.iaaa.cognitive.LessonCorrectionsTest"]
        self.assertEqual({"aStandingInstructionWithNoLessonIsSentBackOnce",
                          "aKeptOrCancelledLessonSatisfiesAStandingInstruction",
                          "aStatedLessonWithoutAStandingInstructionIsSentBackWithItsId",
                          "nothingIsCheckedWithoutTheFieldOrTheTool",
                          "aFailedTransportCannotProveTheLessonWasSaved"}, actual)

    def test_sdk_range_enforces_both_bounds_even_in_one_annotation(self):
        source = """package a
@SdkSuppress(minSdkVersion = 34, maxSdkVersion = 35)
class Sample { @Test fun check() {} }"""
        for api in (30, 33, 36):
            self.assertEqual(set(), tests_in(source, api)["a.Sample"], api)
        for api in (34, 35):
            self.assertEqual({"check"}, tests_in(source, api)["a.Sample"], api)

    def test_a_test_of_the_other_kind_is_left_to_its_own_run_and_an_unknown_one_is_wrong(self):
        self.assertEqual(([], 0), self.judge("PhoneTest", {}))
        self.assertTrue(self.judge("NoSuchTest", {})[0])


if __name__ == "__main__":
    unittest.main()

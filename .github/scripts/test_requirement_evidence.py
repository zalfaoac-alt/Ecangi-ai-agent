import unittest

from requirement_evidence import problems


class RequirementEvidenceTest(unittest.TestCase):
    HERE = {"DraftTest": {"a.DraftTest"}}
    KEPT = ("a.DraftTest", "kept")
    OTHER = ("a.DraftTest", "other")

    def judge(self, name, cases, allowed=()):
        return problems({name: ["CHT-01"]}, self.HERE, {"PhoneTest": {"a.PhoneTest"}}, cases, allowed)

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

    def test_a_class_of_the_same_name_elsewhere_is_no_evidence(self):
        self.assertTrue(self.judge("DraftTest", {("b.DraftTest", "kept"): "passed"})[0])

    def test_a_test_of_the_other_kind_is_left_to_its_own_run_and_an_unknown_one_is_wrong(self):
        self.assertEqual(([], 0), self.judge("PhoneTest", {}))
        self.assertTrue(self.judge("NoSuchTest", {})[0])


if __name__ == "__main__":
    unittest.main()

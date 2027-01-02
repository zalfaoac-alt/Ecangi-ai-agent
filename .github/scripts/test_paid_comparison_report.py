import importlib.util
import pathlib
import unittest

SPEC = importlib.util.spec_from_file_location("report", pathlib.Path(__file__).with_name("paid_comparison_report.py"))
REPORT = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(REPORT)


def side(passed, total=100, group="chat", void=(), fault="MISSING_FACT x"):
    return {(f"Q{i}", 1): {"id": f"Q{i}", "round": 1, "group": group, "void": i in void,
                           "violations": [] if i in passed else [fault]} for i in range(total)}


class PaidComparisonReportTest(unittest.TestCase):
    def test_a_clear_gain_is_better_and_the_reverse_is_worse(self):
        self.assertEqual("BETTER", REPORT.verdict(side(range(40)), side(range(60))))
        self.assertEqual("WORSE", REPORT.verdict(side(range(60)), side(range(40))))

    def test_a_small_gain_is_not_called_one(self):
        self.assertEqual("NO PROVEN DIFFERENCE", REPORT.verdict(side(range(40)), side(range(45))))

    def test_void_questions_are_left_out_on_both_sides(self):
        shared, before, after, improved, regressed, _ = REPORT.judge(side(range(40), void={0, 1}), side(range(60), void={2, 99}))
        self.assertEqual((96, 37, 57, 20, 0), (len(shared), before, after, improved, regressed))
        self.assertEqual(100, len(REPORT.judge(side(range(40), void={0}), side(range(60)), True)[0]))

    def test_a_cut_measurement_proves_nothing(self):
        self.assertTrue(REPORT.verdict(side(range(10), 50), side(range(40), 50)).startswith("NOT ENOUGH"))

    def test_more_harm_or_a_loss_on_his_own_questions_is_not_accepted(self):
        self.assertIn("harmful", REPORT.verdict(side(range(40)), side(range(60), fault="FORBIDDEN_TOOL x")))
        old = {**side(range(40)), **{("O" + k[0], 1): v for k, v in side(range(40), 50, "owner").items()}}
        new = {**side(range(80)), **{("O" + k[0], 1): v for k, v in side(range(30), 50, "owner").items()}}
        self.assertIn("owner", REPORT.verdict(old, new))

    def test_three_answers_to_one_question_are_one_question(self):
        old, new = side([], 1), side([0], 1)
        for r in (2, 3):
            old[("Q0", r)], new[("Q0", r)] = old[("Q0", 1)], new[("Q0", 1)]
        self.assertEqual((3, 0, 3, 1, 0, 1.0), (lambda j: (len(j[0]), *j[1:]))(REPORT.judge(old, new)))

    def test_the_sign_test(self):
        self.assertEqual(1.0, REPORT.sign_test(0, 0))
        self.assertAlmostEqual(0.0019531, REPORT.sign_test(10, 0), 6)


if __name__ == "__main__":
    unittest.main()

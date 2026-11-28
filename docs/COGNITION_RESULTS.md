# Cognition results and stop report

The branch contains the Stage A benchmark, the two baselines, the Stage B decision record, and the Stage B3 framework comparison. The Stage B2 size preflight is on its own branch. Stage C and the Stage D after-runs were stopped under the repeated-failure rule. The production Kotlin diff against `phase8/work` at `e4527aee` is empty.

## Measured baseline

| Metric | Exam 36 | Exam 37 |
| --- | ---: | ---: |
| Hard-rule cases passed | 18/44 | 18/44 |
| Mean factual accuracy among scored responses | 0.945 | 0.937 |
| Agent model calls | 180 | 191 |
| Agent input tokens | 960,718 | 1,043,485 |
| Agent output tokens | 46,118 | 50,423 |
| Mean agent seconds per case | 8.41 | 9.25 |
| Supplied-evidence cases that used web tools | 19/40 | 19/40 |

Seventeen of the web-tool cases appeared in both runs. The baseline document includes per-case costs, objective checks, judge scores, category totals, and the correction to CG12's UNESCO answer key. The judged exam workflows reported the benchmark outcomes successfully. [Baseline](COGNITION_BASELINE.md) · [Exam 36](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/46087794084) · [Exam 37](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/46087857386)

## Repeated build failure

Both downloaded unit-test JUnit reports contain the same three failures and no others. The APK step follows the unit tests, so these runs could not verify an APK.

| Failed test in `ResearchNeedTest` | First failed case | Expected research route | Actual research route |
| --- | --- | --- | --- |
| `arabicExamPrompts` | CG02 | false | true |
| `frenchExamPrompts` | CG03 | false | true |
| `englishExamPrompts` | CG01 | false | true |

The existing regression tests use `ExamScenarios.ALL` as the expected routing inventory. Adding the new benchmark to `ALL` made those tests assert the desired behavior on the intentionally unchanged baseline. Each language assertion stopped at its first new arithmetic case. The two live baseline runs selected the cognition group successfully, and the calculator ran in all five cases that asked for it. The tests measure different things. [First failed build](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/46087794081) · [Second failed build](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/46087857428)

The next implementation needs to preserve the existing routing assertions, give the new exam fixtures a separate inventory for selection, and test the new production routing behavior through its own unit cases. This is documented for review. No unit assertion has been changed. The final stop-report commit uses a documentation-only CI skip to avoid automatically repeating the known failure.

## Decision record and experiment

The ADR identifies closed-evidence routing as the candidate for Stage C. It retains the existing engine, calculator, and quote verifier. The framework review found no benchmark evidence to justify introducing Koog or LangChain4j. [ADR](COGNITION_ADR.md)

The isolated B2 branch reproduced publisher-reported ONNX weight sizes. The smallest pair examined was 457,025,957 bytes, above the 300 MB cap before runtime and tokenizer files. Inference accuracy, retrieval hit rates, APK delta, RAM, latency, and cold-start cost remain unmeasured. No device was used. [B2 preflight](https://github.com/zalfaoac-alt/Ecangi-ai-agent/blob/phase8-codex/ondevice-models-experiment/experiments/ondevice-models/README.md)

Stage D has no after-run metrics, and the existing all-groups exam, branch APK, and branch emulator acceptance have no final verification. Task 3 remains queued behind Cognition.

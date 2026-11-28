# Task 2 — phase8-codex/cognition (spec by Claude, lead integrator)

Owner's directive: give EAGLE deep understanding, logical reasoning, critical analysis, multi-level verification and grasp of the owner's real intent — by adopting what is scientifically and practically proven, not by reinventing it and not by prompt tweaks alone. Quality of reasoning and verified accuracy matter, not answer length or number of model calls. Respect phone limits (memory, battery, data, API quota), data sovereignty (encrypted local memory, no new subscriptions, provider independence).

## What already exists (do NOT rebuild; extend or replace only with evidence)
- Tool-using reasoning loop (ReAct-style, native function calling): iaaa/IAAACore.kt, one revision round guarded by revisionSent.
- Intent and shape: iaaa/cognitive/TurnBrief.kt (dialect, format, contradictions with confirmed memory), iaaa/cite/ResearchNeed.kt (routing chat/research/phone), iaaa/AnswerLanguage.kt, iaaa/cognitive/Arabizi.kt.
- Verification: iaaa/cite/* (CitedAnswerVerifier, SourceSupportChecker, SentenceSourceLinker — sentence-level quotes from fetched sources), iaaa/RevisionRound.kt, iaaa/AnalysisClaimChecker.kt, iaaa/cognitive/AnswerQuality.kt, DeepAnalysis (deep critique) via cleanv2/ChatTurn.kt reviewerFor.
- Memory retrieval: iaaa/deepmemory/HybridRetriever.kt (BM25 + trigrams + concepts, RRF), FactStore (confirmed / provisional / contradicted facts).
- Measurement: the Eagle Exam CI (.github/workflows/eagle-exam.yml), scenarios in app/src/test/java/org/ecangi/agent/exam/ (ExamScenarios.kt append-only; ExamHarness). Trigger a run by editing .github/eagle-exam-request.txt on your branch (keys: only=<ids or groups>, judge=1, enforce=0, run=<next number>) and read the run's artifacts/summary.

## Stage A — Baseline and benchmark
1. Append to ExamScenarios a COGNITION group (at least 40 scenarios; Arabic incl. Lebanese and Arabizi, English, French), each with an objective, machine-checkable pass rule (expected facts/numbers/decision, forbidden claims), covering: multi-step arithmetic and unit/currency reasoning; logic and constraint problems; multi-hop questions needing 2+ sources; false premises the answer must correct; ambiguous requests where the right move is one short clarifying question; contradictions between sources; questions whose honest answer is "unknown / not found"; the owner's real intent (implicit constraints: budget, location Lebanon, language); planning a multi-step task; critical analysis of a weak argument; claims to check against memory.
2. Run the exam on the CURRENT code (no production change) 2 times with judge=1; record per-scenario results, accuracy, model calls, tokens and latency in docs/COGNITION_BASELINE.md. Do not change scenarios after seeing results except to fix an objectively wrong scenario (explain each fix).

## Stage B — Evidence-based selection
docs/COGNITION_ADR.md: for each candidate — ReAct (existing), Chain-of-Verification (Dhuliawala et al. 2023), Corrective RAG (Yan et al. 2024), Self-Consistency (Wang et al. 2022), Plan-and-Solve (Wang et al. 2023), Self-Refine / Reflexion, Least-to-Most, program-aided reasoning (PAL: compute with the arithmetic tool instead of mental math), Koog (JetBrains), LangChain4j, DSPy (Python; only usable offline in CI to optimise prompts against the exam), and anything better you find — give: original paper/repo link, reported gains and on which benchmarks, cost per turn (extra calls, tokens), Android/Kotlin compatibility, licence, maintenance, overlap with what EAGLE has, decision (adopt / adapt the idea / reject) with reasons.

## Stage B2 — Ready-made on-device models (experiment only, isolated)
Evaluate two proven, pre-trained, multilingual small models that run on the phone without internet, as COMPONENTS (not prompts):
1. A natural-language-inference / claim-verification model (e.g. multilingual DeBERTa-v3 or MiniLM fine-tuned on XNLI/MNLI, or a better documented alternative) deciding whether a fetched passage SUPPORTS / CONTRADICTS / DOES NOT MENTION a claim — an independent checker next to iaaa/cite/SourceSupportChecker (never replacing the quote requirement).
2. A multilingual sentence-embedding model (e.g. multilingual-e5-small or better) for meaning-based memory retrieval, fused into HybridRetriever's RRF as one more ranker (BM25/trigram/concepts stay).
Rules:
- Separate branch phase8-codex/ondevice-models-experiment, from your cognition branch. ONNX Runtime (official Microsoft Android artifact) is the only runtime allowed for the experiment; prefer int8-quantised models; licences must allow commercial use (state each). Models bundled or fetched only from the model's official Hugging Face repository. Nothing from this branch is merged without Claude's approval.
- Report numbers: (a) accuracy gain vs. the current checker/retriever (Arabic incl. Lebanese and Arabizi, English, French) — use the HybridRetriever benchmark and a labelled set of ≥100 claim/passage pairs built from real source quotes; (b) APK size increase; (c) RAM at load and per inference; (d) latency per inference (state device/emulator; the owner's Realme C67 / Snapdragon 685 must confirm); (e) cold-start cost.
- Acceptance bar (else reject): the verifier catches clearly more unsupported claims with no increase in wrongly rejected supported ones; the embedding ranker improves memory hit@1/hit@3; combined size ≤ 300 MB; inference ≤ 300 ms per item on a mid-range phone.
- Privacy: models run fully on the phone; nothing leaves it because of them.

## Stage B3 — Frameworks (evaluation only)
Koog and LangChain4j vs. EAGLE's engine (IAAACore, governance/ActionGate, execution/*): what they would replace/add, Android compatibility, size, licence, maintenance, migration risk. Do not add either. Put the comparison and a recommendation in docs/COGNITION_ADR.md.

## Stage C — Implementation (only adopted techniques)
- A small, pure, tested strategy router choosing per turn, from TurnBrief/ResearchNeed signals and a cheap risk estimate: DIRECT; PLAN-AND-SOLVE for multi-step; PAL (force the arithmetic tool for any non-trivial number); CoVe for factual claims not already backed by fetched-source quotes (verification questions answered independently of the draft); CRAG-style retrieval grading for research (score relevance of sources/memory; if weak, rewrite the query and search once more; if still weak, say so honestly); SELF-CONSISTENCY (2–3 samples, majority) only for hard reasoning — or whatever Stage B justified.
- Budget guard: hard cap on extra model calls per turn (default 2, configurable), fewer on data saver; every extra step skippable without breaking the answer; Stop cancels everything (never swallow CancellationException).
- Honest output: verified claims keep their quotes; unverified ones are labelled; never "verified" without evidence. Nothing private leaves the phone beyond today (governance/OutboundPolicy); the Gemini fallback receives no more than today.
- Integrate where the code already decides (ChatTurn.reviewerFor / IAAACore revision round / research flow) — no parallel second engine. Files ≤ 300 lines, each with a *Test.kt.

## Stage D — Proof
Rerun the same exam 2 times with judge=1. docs/COGNITION_RESULTS.md: per-group accuracy before/after, regressions (each explained or fixed), extra calls/tokens/latency per turn, and the full existing exam (all groups) showing nothing else regressed. A technique that does not clearly improve its target group, or regresses another, is removed.

## Working mode
Run A → B → B2/B3 → C → D continuously; Claude monitors branches, commits and CI on GitHub. Push small commits at least after every stage, message prefixed with the stage. All brief rules stay in force. Anti-loop: the same failure twice → stop and write the report in the PR; at most 6 exam runs without reporting. When finished: PR into phase8/work (do not merge) with the full report, then Task 3 (docs/codex/TASK3_DOCUMENTS.md).

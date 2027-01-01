# Eagle handover (Claude, 26 Nov 2026, end of session)

Owner: non-technical, phone only, ar/en/fr; reply in short plain Arabic; copyable items in their own code blocks.
Repo zalfaoac-alt/Ecangi-ai-agent. Work branch phase8/work; stable phase7/modules (fast-forward only with the
owner's approval each time). Stable = work = 1e6ea27 at the end of this session.

## Done this session (all on stable)
- F1 field fixes (routes, fail-closed provider errors, retries 1/3/6 s, typed key errors, retry bubble,
  scanned PDF via PdfRenderer, 1600 px images, 402/429 messages, Gemini 3-model fallback, timeouts).
  Owner phone checks passed: 1 (clarify), 2 (text PDF). Pending: 3 (scanned PDF), 4 (image: Gemini
  "busy", probably free-tier limit), 5 (airplane mode: fixed to keep the bubble + Retry; retest).
- W2 verification: NumberMatch (rounding/calculation/cited-page figures), QuoteWidening, CJK numbers,
  revision >10%, preferOriginal; exam runs the app's reviewer. Verified 79-88%, judge 0.77-0.82.
- R1/R2 deep analysis: DeepAnalysis.isDeep routes analysis requests to the in-app DeepResearchEngine
  (port of dzhng/deep-research, MIT) with verbatim-quote learnings; critic round exists but is OFF
  (made reports worse, exam 24). Exa (ExaPages, owner's key) feeds page text when a key is saved.
  Exam K3 = owner's question. Tried and reverted: Wikipedia official links (R1.3).
- SI v1: FailureLog + ImprovementProposals + Settings > Improvements (agent proposes, owner decides).
- S1 screen control: EagleAccessibilityService (port of droidrun-portal d5349c2, last MIT release; later
  versions are AGPL), tools screen_read/tap/type/scroll/back/home/open_app, floating STOP, banking/
  password apps blocked, send/pay/delete/confirm left to the owner. Module "screen" (HIGH, off by default).
- Exam request currently only=deep (to save Exa credit). Set only=all for full runs.

## Next
1. Owner phone test: deep question, screen control (enable module + Android Accessibility; allow
   restricted settings if Android asks), F1 checks 3-5.
2. When the owner adds GitHub secret EXA_API_KEY: run the deep exam and compare with exam 25
   (K1 0.71, K2 0.63, K3 0.54 without Exa).
3. Screen control hardening from the owner's feedback; then photos/files (MediaStore), calendar read.
4. Imported-code rule: prefer proven open-source code with a permissive licence (MIT/Apache); check the
   licence at the exact commit; credit it in the file header.

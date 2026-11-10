# ميثاق بوابة الجودة السيادية — SOVEREIGN-GATE-v1.0

**القاعدة الذهبية: البوابة خادم، لا سيد.** هذه البوابة تحمي البناء، ولا تحل محل قرار المالك أو التحقق الميداني.

## القواعد السبع
1. **Automation Serves, Never Rules:** كل فحص له غرض محدد؛ يُراجع ويُبسّط إذا أصبح عائقاً غير مبرر.
2. **Real Errors:** Kotlin compilation, failed unit tests, APK build/signature failures, required release signing secrets fail. Lint warnings and optional style rules do not block this gate.
3. **Configurable:** Repository variables `SKIP_PHASE_1` through `SKIP_PHASE_6` or manual workflow inputs can skip the corresponding stages. **Caution:** skipping tests cannot certify a fully tested release; review artifact status before deployment. Kotlin compilation remains mandatory.
4. **Experiment Freedom:** branches named `experiment/*`, `wip/*`, or `try/*` compile Kotlin but bypass the six phases and APK publication.
5. **Regression Without Stifling Innovation:** when an old test fails, inspect whether the behavior or the test expectation is wrong. Update obsolete tests only with evidence; never weaken a test solely to make CI green.
6. **Self-Audit:** separate workflow checks YAML, six stage names, mandatory compilation/test/build steps, upstream conclusion and report artifact. Reports its own result independently. An upstream run is not retroactively changed by the downstream audit.
7. **Stateless:** each CI run starts from checkout, uses no external state database, and publishes run-specific reports and APK artifacts.

## Six stages and failure conditions
| Stage | Purpose | Blocks on | Does not block on |
|---|---|---|---|
| phase1-input-validation | Confirm credential validation source and tests exist | Missing files | Warnings |
| phase2-preflight | Confirm preflight source exists | Missing implementation marker | Formatting |
| phase3-discovery | Confirm Groq/Gemini/OpenRouter discovery source exists | Missing discovery marker | Live API unavailable in offline CI |
| phase4-tests | Execute unit tests | Nonzero Gradle test exit | Lint warnings |
| phase5-recovery | Check routing regression tests are included | Missing regression file or integration marker | Style |
| phase6-diagnostics | Check diagnostic export implementation | Missing export marker | Optional enhancements |

**Important limitation:** source presence checks are not proof of correct runtime behavior. Phase 4 is the actual automated unit-test gate. Provider credentials and live API connectivity require separate opt-in integration tests. Coverage percentage is not enforced.

## Operation
- GitHub → Actions → **Sovereign Quality Gate (6 Phases)** → **Run workflow** → **Run workflow**.
- After completion, inspect **Artifacts → quality-gate-report → summary.md**.
- Then inspect the separately triggered **Quality Gate Self-Audit** run and its **self-audit-report**.
- Add variables in Settings → Secrets and variables → Actions → Variables: `SKIP_PHASE_1` … `SKIP_PHASE_6` set to `true` only when a documented exception is approved.
- The signed release build requires repository Actions secrets: `IGNACIO_KEYSTORE_BASE64`, `IGNACIO_KEYSTORE_PASSWORD`, `IGNACIO_KEY_ALIAS`, `IGNACIO_KEY_PASSWORD`.
- `GROQ_API_KEY`, `GEMINI_API_KEY`, `DEEPSEEK_API_KEY` are **optional for this offline CI gate**; do not inject real user keys into build artifacts. These are needed only for separately authorized live provider tests.
- Signing secrets are not printed. If absent, a release build fails explicitly; experimental compile-only branches do not require them.
- To port this gate to a different Android project, adapt Gradle task names, paths, Android SDK, signing configuration, branch rules, and permissions. Copying the files alone does not guarantee compatibility.

## Auditing
The self-audit workflow runs with read-only permissions and checks out the exact commit from the completed run. It does not execute untrusted PR code with secrets. Its checks are intentionally independent. GitHub's Actions interface displays upstream and downstream outcomes separately; branch protection can require both checks.

## State
This charter documents the implementation, not a claim that the workflow has passed CI or that the APK has been validated on a phone.

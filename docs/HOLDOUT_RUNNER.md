# HOLDOUT RUNNER — private workflow design (not implementation)

Dec 14, 2026. TASK 9. Design for Claude/owner review; no workflow, repository, secret or test run created by this task.
Target: public https://github.com/zalfaoac-alt/Ecangi-ai-agent at an exact owner/Claude-approved 40-character commit SHA.
HOLDOUT v1.1 supplied SHA-256: 426dcb20700da86d22e9346d5355deb6e25318baed147bb780412df72002efa5.
GPT did not access the corpus. Claude/owner verify which original byte representation this digest covers before use.

## 1. Trust and custody

Owner and Claude alone control cases, expected verdicts, private runner and artifacts. Dot never sees them, including logs, intermediate files, caches, or private repository access. GPT may verify the public design only unless owner/Claude explicitly authorize access consistent with this custody.
Do not use the public repository's Actions or add private tests to public commits. The public target is verified public, so no PAT is needed to fetch it.
Proposed private repo name: eagle-holdout-private (owner may choose another). Not a fork. Keep PRIVATE permanently; no public mirror, Pages, webhook, external upload, shared connector or collaborator with Dot access.
Use one repository Actions secret: HOLDOUT_DECRYPTION_KEY, a random high-entropy encryption key held by owner/Claude, not a GitHub token or provider key.
Private repo stores authenticated encrypted corpus (e.g. AES-256-GCM envelope using a reviewed implementation, fresh nonce per encryption; schema/version and digest authenticated). Never commit plaintext, expected results or the key. Exact encryption tooling and canonical bytes require Claude review.
Keep owner-controlled recovery copy of the key and original corpus offline. Never paste keys/cases into chat, issues, shell commands or logs. No new paid plan, purchase or provider call.

## 2. Source-grounded integration seam

At S2 candidate 206720d198d091aa43f32bb0f045e872de1d21c9:
- app/src/main/java/org/ecangi/agent/iaaa/selfcheck/AuditSuiteRunner.kt runs the declared catalog in LOCAL/FIXTURE modes; LIVE is explicitly unsupported in that runner.
- AuditDecision.kt implements evidence-based verdicts PASS, FAIL, NOT_APPLICABLE, INSUFFICIENT_EVIDENCE.
- AuditScenarioCatalog and AuditSuiteRunner are not a verified arbitrary HOLDOUT file ingestion API.
Use a private test adapter compiled against the exact candidate's real audit entry points. For Kotlin internal visibility use the same test module/friend-path mechanism where needed, in a disposable build only.
The adapter maps private inputs to actual evidence/trace evaluators and captures full verdict vectors (execution, operation, goal and other applicable rules), without editing evaluator logic, replacing predicates, or consulting expected answers. It must exercise the actual audit engine and relevant scenario path rather than a parallel reimplementation.
For each target SHA Claude reviews real signatures, applicable Android/JVM requirements and evidence provenance. Cases requiring device behavior need a private device/emulator execution path with equivalent isolation, not a host approximation.
Adapter mapping and canonical case schema remain UNVERIFIED until private corpus inspection; no claim that a ready-made arbitrary-case API exists. No production code is authorized by this design.

## 3. Private repository layout (proposed)

- .github/workflows/holdout.yml — manually dispatched, trusted private workflow (not created here).
- harness/ — owner/Claude-reviewed adapter, input validation, isolation supervisor, comparator, report allowlist and synthetic control tests.
- corpus/holdout-v1.1.enc — authenticated ciphertext only.
- corpus/manifest.json — non-sensitive version, expected digest and encryption envelope metadata; no case data.
- No private test output committed to Git. Only final minimized verdict artifact uploaded privately.

## 4. Workflow contract

Manual workflow_dispatch on the trusted private default branch with target_sha input.
No push/pull_request/pull_request_target, repository_dispatch, workflow_run or public callbacks. No automated retest of new public commits. Protect changes to the workflow and harness through owner/Claude review.
Use permissions contents: read (all other scopes absent); no public repo token, no id-token, no write-back. Pin official Actions and dependencies by reviewed immutable commit/hash, not moving tags. Verify runner images/toolchain and trust boundaries before secret use.
Only owner/Claude may dispatch. If GitHub plan, access, isolation, or quota is insufficient, BLOCKED; do not add paid services or weaken isolation.

A. Validate input strictly as a full 40-hex Git SHA, pass through an environment variable/argument (not shell interpolation). Check out public repo at exactly that SHA with persist-credentials false, no unreviewed submodules, verify HEAD and source identity. Reject wrong repo, wrong SHA or unreviewed dependency changes.
B. Build audit target and private adapter in an isolated disposable sandbox with NO corpus, expected verdicts, decryption key, Actions credentials or private workspace mounted. Review dependencies and build scripts; resolve verified dependencies before disabling network. No public source code executes on the trusted host. Pin toolchain (check actual target Gradle/JDK/SDK). Do not persist caches or intermediate artifacts. Use one private job with separate sandbox phases; do not upload compiled targets as CI artifacts.
C. The trusted supervisor verifies isolation and decrypts corpus only in a designated private step, with secret scoped to that step and no command tracing. Use authenticated decryption, verify original bytes against supplied SHA-256, schema/version and unique opaque case IDs. Wrong key, digest or schema => fail closed; no fake verdict. The trusted supervisor keeps expected verdicts outside the candidate sandbox.
D. Inject ONE case's input (not expected verdict, other cases, corpus metadata, secret or private file) through a bounded IPC/stdin channel into the real audit engine adapter. Use a fresh isolated process/sandbox per case, immutable candidate code, no outbound network, no host sockets, no privileged mode, no host mounts or Actions env/tokens, restricted filesystem and resources. Use a reviewed isolation mechanism (e.g. hardened VM or container with validated network/filesystem restrictions); do not claim ordinary checkout or container alone is a sufficient security boundary. Kill on timeout, stop or unexpected effect. No automatic retries for a mismatched case.
E. Supervisor parses a bounded enum-only verdict vector via dedicated channel, validates applicable rules and execution evidence against the private contract, and compares outside the candidate process. Do not trust a candidate's self-reported pass. Capture raw output privately in memory only as needed; never forward stdout/stderr, stack traces, Gradle/JUnit reports, screenshots, logcat or trace data to Actions logs. Disable caches and test report uploads. Suppress command echo and debug flags; avoid candidate-controlled GitHub workflow commands. No case IDs supplied by the candidate.
F. Validate complete one-to-one coverage of all expected case IDs and exactly one final match/mismatch per evaluated case. An execution/parse failure is a mismatch only if the private contract defines it as such; otherwise fail the run as incomplete, not a completed verdict. Never synthesize success, collapse INSUFFICIENT_EVIDENCE into PASS, skip missing cases or tune the candidate against HOLDOUT.
G. Allowlisted serializer writes the only uploadable file, verdicts.json, mapping opaque case IDs to match/mismatch. For example (synthetic IDs, not real cases): {"example-01":"match","example-02":"mismatch"}. No prompts, answers, evidence, tool calls, model output, expected/actual verdict vectors or private corpus metadata. No additional file upload. GitHub run metadata and target SHA in trusted run record identify candidate; no case data in run summary, logs or artifact names.
H. Upload that exact file to a private Actions artifact using reviewed pinned upload-artifact action, short retention (proposed 7 days or owner choice), no public release or comments. Validate artifact contains only the allowlisted file and schema. Workflow fails if any mismatch or incomplete case coverage; only complete all-match can pass. Incomplete runs publish no fabricated verdict file. Destroy ephemeral plaintext, sandbox and temporary data on all exits; do not claim secure erase guarantees on hosted storage. Never persist plaintext to disk where avoidable.

Security note: build output remains untrusted even if source was public and CI passed. Validate sandbox escape resistance, output allowlist and secret isolation with synthetic hostile fixtures before real corpus. GitHub masking is not a substitute for isolation or output suppression. Candidate necessarily sees its own single case input in order to evaluate it; private expected verdicts and full corpus never enter its boundary. No network/live provider use in initial HOLDOUT. If a case needs live or Android execution that cannot meet isolation, stop and return BLOCKED to Claude rather than expose it.

## 5. Acceptance for private harness implementation (future)

- Synthetic all-match, mismatch, missing, duplicate, invalid enum and malformed verdict coverage; no false PASS.
- Wrong target SHA, wrong key, wrong corpus digest, tampered ciphertext and schema reject before case execution.
- Probe candidate reads env, neighboring files, network, logs/workflow commands, attempts exfiltration or writes outside sandbox; deny and verify no sensitive leak in logs or artifact.
- Confirm expected answer never visible to candidate; fresh process for every case, no persistent state between cases.
- Compare actual engine result through private adapter to known public controls; mutation test shows critical bad evaluator caught, honest control not rejected.
- Verify exact target SHA and full provenance, private repository visibility/access, only one allowed artifact, absence of raw cases/answers/keys, no public writes and no paid calls.
- No weakening of normal JVM/Android/Live gates. HOLDOUT verdict is additional independent evidence only.
- Initial run requires Claude approval of adapter and sandbox, owner/Claude custody, and owner-authorized available CI budget; do not spend against the USD 20 Self-Audit cap without checking ledger. No live paid call here.

## 6. Owner phone instructions (GitHub website)

Use Chrome (or another mobile browser), signed in as the owner. If Settings or menus are hidden, browser three-dot menu > Desktop site, then zoom as needed. Use the browser rather than relying on GitHub mobile app feature parity.

Create the private repository:
1. Open https://github.com/new (or GitHub + menu > New repository).
2. Owner: select your own GitHub account zalfaoac-alt. Repository name: eagle-holdout-private (proposed; choose an unused name).
3. Visibility: select Private, NOT Public. Enable Add README if needed to create the default branch. Do not import/fork the public repo.
4. Tap Create repository. Check the Private badge next to the repository name before adding anything.
5. Settings > Collaborators (or Collaborators and teams / Manage access). Do not invite Dot or grant any integration access that would give Dot the private data. Only owner/Claude may administer this repository. Verify actual access, including any all-repository app installation, before adding corpus. If access cannot be verified, stop.

Add exactly one repository Actions secret:
6. In the new PRIVATE repo, open Settings. Under Security open Secrets and variables > Actions.
7. Under Repository secrets tap New repository secret.
8. Name: HOLDOUT_DECRYPTION_KEY. Secret: paste the high-entropy key from the owner/Claude-approved local encryption preparation, not the HOLDOUT JSON or its SHA-256, not a GitHub password or PAT. Do not improvise a key or encrypt from the phone if the approved encrypted bundle is not ready.
9. Tap Add secret. Verify only the secret name appears. Never send its value to GPT/Dot or take a screenshot of it.
10. Settings > Actions > General: verify Actions allowed only for reviewed workflow needs, default workflow permissions read-only; disable approval of pull requests by Actions. Check existing plan/quota; do not enable paid billing.
11. Claude/owner privately add the reviewed workflow, adapter and encrypted corpus; check Private again before commit. No actual cases in Git. The owner need not paste raw files or secret into this chat.
12. After Claude confirms harness acceptance, Actions tab > select the private HOLDOUT workflow > Run workflow > select trusted default branch > enter full approved target SHA > Run workflow. View completed run and download only verdicts artifact from its Artifacts section. If Run workflow absent, workflow is not yet installed on default branch; do not run in public repo instead.
13. Send Claude only the authorized private verdict receipt; do not send cases, expectations or artifact links to Dot.

Official GitHub UI/security references (checked Dec 14, 2026):
- https://docs.github.com/en/repositories/creating-and-managing-repositories/creating-a-new-repository
- https://docs.github.com/en/actions/how-tos/write-workflows/choose-what-workflows-do/use-secrets
- https://docs.github.com/en/actions/reference/security/secure-use

## 7. State

DESIGN ONLY. No private repository created; no key generated or read; no HOLDOUT bytes accessed; no workflow executed; no verdict asserted. Owner and Claude must approve actual private configuration and adapter before first HOLDOUT execution.

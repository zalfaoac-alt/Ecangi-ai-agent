# EAGLE — Advanced Learning — AL-01 evidence package

Frozen candidate: `be7abaa1adcfd5dade52f151ada01aa7094e53ea`, tree `545a5b6f59f4ae6a5caee33f46fd5ae3a1b5e015`
Branch: `advanced-learning-al01`. Base: the reviewed `7176d2d19982ed494405b96fbb8d95aadefd2e38`.
Repository: zalfaoac-alt/Ecangi-ai-agent. Not merged. `eagle-final-premerge` (`e7326f86`) and `main` were not touched. No APK published.
Author's evidence, not acceptance. The verdict is GPT's.

## 1. Verdict on the finding: CONFIRMED and reproduced

Lifecycle traced: tool records of one request (`NativeToolOrchestrator`) -> `ChatTurn.runTurn` -> `ExperienceObserver.observed` -> `keep` -> `ExperienceKeeper.count` (counts) or `.defer` (inbox) -> `SecureJson.write`.
On 7176d2d1 the switch and Stop were read once in `observed` and never again. Found on unchanged code:

| # | Defect | Test that was red |
| --- | --- | --- |
| 1 | Stop, switch-off or stop-all between check and write: still counted | 3 tests `...CountsNothing` |
| 2 | Stop then quick resume, or off then on: the old request was revived | 2 tests `...DoNotReviveIt`, `...DoesNotReviveIt` |
| 3 | A write landed after Stop or the switch had returned | `afterStopReturnedNoWriteLands`, `afterTheSwitchReturnedNoWriteLands` |
| 4 | An observation waiting in line was counted after Stop | `anObservationWaitingInLineIsNotCountedAfterStop` |
| 5 | The deferred path (inbox) wrote without authorization | `aDeferredObservationNeedsTheSameAuthorization` |
| 6 | Same observation twice in a batch, or an older one replayed: counted twice | 2 tests in `ExperienceStoreTest` |

Red run **51415350415**, branch `advanced-learning-al01-repro` (tests only, never merge): these 11 failed, nothing else.
Also corrected, found by reading and not reproduced on the old code: clearing the counts left the waiting observations, which would have come back later.

## 2. Correction

- `LearningPermit` (new, 45 lines): taken in `ChatTurn` before any tool runs, bound to the module generation and the Stop generation. Once ended it never holds again.
- It is asked again inside the store, right before the counts file or the inbox file changes.
- Stop and the switch revoke first, then wait for a write already under way. So nothing is written after they return.
- `ModuleRegistry.stillCurrent` takes no registry lock: the switch holds that lock while it waits, so a lock there could deadlock.
- Observations are de-duplicated inside a batch and against the last 1000 counted ids.
- `ExperienceObserver.forget`: his order to clear the counts also clears what waits.

## 3. Order items

| Item | Evidence |
| --- | --- |
| 1 Trace | Section 1 |
| 2 Deterministic tests | `LearningAuthorizationTest`: a step placed on the use of the sealing key, between check and write, using the real observer, stores, switch and Stop |
| 3 Commit boundary | `ExperienceStore.absorb`, `ExperienceInbox.add`, `LearningPermit.write` |
| 4 Stop and disable | 12 tests in `LearningAuthorizationTest`, 4 in `LearningPermitTest`, 1 on Android 14 and 15 |
| 5 Committed records kept | `whatWasStoredWithAuthorizationSurvivesStopAndIsCountedOnce` (green before and after); committed file compared byte for byte |
| 6 Deferred observations | tests of rows 5 and 6; `whatWasNeverStoredEndsWithItsPermitAndTheRestIsCounted` |
| 7 Facts, inferences, standing, one-time | no code changed there; `LearningPhase12Test` all passed |
| 8 No wider authority | no code changed there; `LearningGovernanceTest`, `LearningReviewTest.governanceNeverReadsLearningAndOnlyHisScreenDecides`, `LearningModuleTest` all passed |

No existing `@Test` or assertion line was removed (diff checked). `ExperienceKeeperTest` and `MemoryProtectionFlowTest` now pass a permit, which the internal functions require.

## 4. Official runs on the exact frozen SHA

| Gate | Run | Result |
| --- | --- | --- |
| Minimal Core | 51418847706 | success |
| Quality Gate | 51418852149 | success |
| JVM unit tests | 51418856250 | success: 3341, 0 failed, 1 skipped (`realAgentAgainstTheSpecification`) |
| Android API 34 and 35 | 51418861453 | success: 177 each, 0 failed, 1 skipped each (`encryptedTransferAcrossReinstall`) |
| Encrypted memory transfer | 51418866767 | success |

| Measure | 7176d2d1 | be7abaa1 |
| --- | --- | --- |
| Line coverage | 20757/29592 (70.1440%) | 20793/29623 (70.1921%) |
| Branch coverage | 19289/31827 (60.6058%) | 19315/31843 (60.6570%) |
| Detekt | 6684 | 6684, no rule higher |

The floor was measured by run 51417390371 on the parent code. It and the earlier run 51415654896 stopped at the ratchet because the denominators were still those of 7176d2d1. The earlier one also had one extra Detekt style finding in a new test; the test was corrected, not the limit.

Artifacts (id, name, sha256):
- 17697637501 red JUnit: 301dd624305ab02a168de020eee056364052daac4729c858d2c71fa0eb2855cc
- 17699473136 final JUnit: 8e6bd249547231222869be5af6853ce5a70dce241daa06632551a9455bf115da
- 17701000474 Android 34 JUnit: 9fe530a02cc601e6690f9c2e415cab3dec53944d628294b8244db40d635c79ef
- 17701510082 Android 35 JUnit: 8dfe40adf277313246d57d4fa0bf07a6d251af6f22ff3d25606915136b935d1b
- 17700490448 Kover and Detekt: d69e3a9d5cf87abda1936b1a9ce72503e5a7f89e8765e1fb0da91dab9b02968b
- 17698868709 Lint: 46581d1e1adaf2f7d3351820f35c38b869acec5ef00d0d1d9383bebf3ca8628b

## 5. Coordination with Memory Recovery

While this ran, `memory-recovery` moved to `c0abe8be` and changed four of the same files: `Experience`, `ExperienceKeeper`, `ExperienceObserver`, `ExperienceStore`.
**Its new `settle()` counts waiting observations before each backup without a permit. Merged as it is, it would reopen AL-01 for observations held only in the process.**
Tested resolution: branch `advanced-learning-al01-with-memory`, `e5f34c02b451977858e294ed7ec4559d7a5888ed`. It keeps their restore rule and `settle()`, and makes `settle()` honour the permit. JVM run 51422477503: 3374 tests, 0 failed, 1 skipped, GPT's adversarial JVM probes included. It is a preview: no Android run and no quality floor.
Whoever merges second must take the four files from that commit.

## 6. Limits

- Stop waits at most 2 seconds for a write under way. If storage hangs longer, Stop returns and that one write may still land. Chosen so that storage can never block Stop.
- An observation that never reached storage (counts and inbox both refused) is dropped if Stop or the switch comes first. It was never committed, and the owner's rule is that stopped work does not resume.
- Observations already stored in the inbox with authorization are counted at the next authorized request.
- Not tested on the owner's own phone.
- Not saved in Google Drive / EAGLE MASTER: Drive is not connected here.

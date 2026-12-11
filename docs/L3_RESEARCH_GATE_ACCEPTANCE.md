# L3 research acceptance on the isolated Dot branch

Baseline: ee8dc0d7b80e8670072170f188c58895133b2c41. No integration, release, live provider call or APK publication.

| Requirement in GPT's matrix | JVM regression / real boundary checked |
|---|---|
| L3-F01: one entry | DeepResearchEntryTest.modelRequestLaunchesRealSearchIncludingTheCounterCall; false, text true, no call and owner no-web controls are covered in the two boundary tests |
| DR-01 / L3-F03: four pages and figures | ResearchMeasurementsTest.fourSourceResearchProducesVerifiedConclusion: four port fixtures, source IDs, real local arithmetic receipts for +20%, +4% and −4%, and a bounded scripted conclusion |
| DR-02 / L3-F05: counter-evidence | ResearchMeasurementsTest.counterEvidenceChangesUnsupportedConclusion: the opposing fixture appears only after a purpose-tagged native search and is actually read and supplied to the report |
| DR-03 / DR-03B: contradiction | ResearchMeasurementsTest.sameScopeConflictingPrimarySourcesRemainUnresolved and differentUnitsOrPeriodsAreNotFalseContradictions: both 120,000/110,000 values and 20%/10% growth are retained; no selected or averaged value |
| DR-04 / L3-F10 / L3-F11 | DeepResearchGateTest.fourUrlsButTwoValidPagesCannotCompleteResearch: failed and blank receipts do not count; two valid pages are insufficient |
| DR-05 / L3-F04 | DeepResearchGateTest.repeatedAndAliasedSourcesCountOnlyOnceWithoutDiscardingMaterialQueries: tracking, fragment, equivalent URL and exact-copy deduplication, preserving content-bearing queries |
| DR-06 / L1-F09 | DeepResearchGateTest.researchPromptAloneCannotPassAcceptanceGate and requiresFourDistinctFetchedPagesAndExecutedCounter: prose and result-body hints cannot stand in for native evidence |
| L3-F12: bounded run and visible status | ResearchMeasurementsTest.researchLimitReturnsHonestPartialResult: real call cap, incomplete status, and notice in the rich cited and reloaded UI data |

COMPLETE is a count of completed research work, not a verdict on any claim. Native contradiction rendering is conservative: comparable fields and claimed original publisher attribution must be found in actual page excerpts. Publisher metadata is self-declared, not an independently authenticated origin. Exact-copy deduplication is not a general syndication or common-origin detector. This scope does not establish behaviour with a live model/search provider or visual Android acceptance. The older lexical routing functions exist only in JVM baseline fixtures; the owner's no-web boundary remains enforced.

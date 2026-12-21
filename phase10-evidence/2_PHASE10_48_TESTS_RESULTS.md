# Phase 10 Overnight — 48 unit test results

Source: JUnit XML in artifact 17426483829 (junit-reports), Minimal Core run 50776502795, job 156691853373, head bcfa885538ac7dbc1e07431eb5e9810d903198da.
Artifact zip SHA-256: 5fcd02f84b14839eaa99e14f665079ee63cbbb557579e74d92c5c1a573aea46c
Extracted unchanged; per-file SHA-256 in 2_junit_phase10/SHA256SUMS.txt.

| # | Class | Test | Time (s) | Result |
|---|---|---|---|---|
| 1 | MorningBriefTest | anUnmeteredCostIsUnknownNeverZero | 0.0 | PASSED |
| 2 | MorningBriefTest | everyReasonHasPlainWords | 0.003 | PASSED |
| 3 | MorningBriefTest | theBriefSaysWhatEachTaskDidWithItsVerifiedFinding | 0.007 | PASSED |
| 4 | OvernightModuleTest | aPageOrDocumentCanNeverQueueNightWorkUnasked | 0.0 | PASSED |
| 5 | OvernightModuleTest | aStopReadsNoSwitchAndAnIncompletelyPricedDayHasNoCost | 0.001 | PASSED |
| 6 | OvernightModuleTest | addingQueuesTheTaskForTonightAndWakesTheNightRun | 0.002 | PASSED |
| 7 | OvernightModuleTest | cancellingRemovesOnlyAWaitingTask | 0.002 | PASSED |
| 8 | OvernightModuleTest | invalidRequestsQueueNothing | 0.001 | PASSED |
| 9 | OvernightModuleTest | statusShowsWhatWaitsAndTheLastBrief | 0.002 | PASSED |
| 10 | OvernightModuleTest | stepsAreTrimmedAndOnlyTheStepsFieldIsAccepted | 0.002 | PASSED |
| 11 | OvernightModuleTest | switchingOffAndStraightBackOnRevivesNothing | 0.003 | PASSED |
| 12 | OvernightModuleTest | theOwnersStopCancelsTheWorkAndTheTasks | 0.008 | PASSED |
| 13 | OvernightModuleTest | threeToolsAllClassifiedAndNoneAskingForSecretPermissions | 0.0 | PASSED |
| 14 | OvernightPolicyTest | aNightNeverRunsMoreThanTheStepLimit | 0.0 | PASSED |
| 15 | OvernightPolicyTest | anOpenNightEndsAtItsClosingHour | 0.001 | PASSED |
| 16 | OvernightPolicyTest | atAPeakHourItRunsAnywayWhenNoOffPeakTimeIsLeftTonight | 0.001 | PASSED |
| 17 | OvernightPolicyTest | atAPeakHourItWaitsForTheNextOffPeakHourWhenTimeRemains | 0.001 | PASSED |
| 18 | OvernightPolicyTest | beforeTheNightItWaitsForMidnightInThePhonesZone | 0.0 | PASSED |
| 19 | OvernightPolicyTest | insideTheNightAtAnOffPeakHourItRuns | 0.0 | PASSED |
| 20 | OvernightPolicyTest | stopAndSwitchingOffEndTheNightEvenBeforeItStarts | 0.001 | PASSED |
| 21 | OvernightPolicyTest | theBudgetIsCheckedWhenTheNightComesNotBefore | 0.0 | PASSED |
| 22 | OvernightPolicyTest | theWindowFollowsTheZoneTheNightIsIn | 0.0 | PASSED |
| 23 | OvernightPolicyTest | unfinishedWorkResumesAtTheNextNightNotAtOnce | 0.001 | PASSED |
| 24 | OvernightRunnerTest | aFailedStepIsNotRetried | 0.002 | PASSED |
| 25 | OvernightRunnerTest | aStepCutShortIsReclaimedByTheNextRunNotLost | 0.004 | PASSED |
| 26 | OvernightRunnerTest | aTaskRunningUnderAnotherLeaseIsNeverTaken | 0.003 | PASSED |
| 27 | OvernightRunnerTest | beforeTheNightItWaits | 0.002 | PASSED |
| 28 | OvernightRunnerTest | nothingQueuedMeansNothingToDo | 0.001 | PASSED |
| 29 | OvernightRunnerTest | stopBeforeTheNightCancelsWaitingWorkSoItNeverStartsLater | 0.003 | PASSED |
| 30 | OvernightRunnerTest | stopDuringARunningStepCancelsItForGoodAndAQuickReEnableRevivesNothing | 0.009 | PASSED |
| 31 | OvernightRunnerTest | stopEndsTheNightAndNothingIsRescheduled | 0.006 | PASSED |
| 32 | OvernightRunnerTest | switchingOvernightOffCancelsLikeStopAndStopTwiceChangesNothing | 0.002 | PASSED |
| 33 | OvernightRunnerTest | theClosingRunClosesOnlyAnOpenNight | 0.005 | PASSED |
| 34 | OvernightRunnerTest | theFirstStepOpensTheNightAndTheLastOneClosesIt | 0.008 | PASSED |
| 35 | OvernightRunnerTest | tonightsCostIsUnknownRatherThanGuessed | 0.0 | PASSED |
| 36 | OvernightRunnerTest | whenTheNightClosesUnfinishedWorkWaitsForTheNextNight | 0.005 | PASSED |
| 37 | OvernightStoreTest | aDamagedPlanIsSetAsideNotOverwrittenOrTrusted | 0.001 | PASSED |
| 38 | OvernightStoreTest | aNightIsCountedClosedAndKeptForTheBrief | 0.004 | PASSED |
| 39 | OvernightStoreTest | aQueuedTaskIsKeptOnceInOrderAndSurvivesARestart | 0.001 | PASSED |
| 40 | OvernightStoreTest | removingReportsWhetherTheTaskWasWaiting | 0.001 | PASSED |
| 41 | OvernightStoreTest | thePlanHoldsIdsAndCodesOnly | 0.002 | PASSED |
| 42 | OvernightWorkerTest | aCompletedStepIsCheckpointed | 0.004 | PASSED |
| 43 | OvernightWorkerTest | aFailedStepIsPausedAndABudgetStopGoesBackToWaiting | 0.007 | PASSED |
| 44 | OvernightWorkerTest | aStopBeforeTheStepStartsSendsNothing | 0.005 | PASSED |
| 45 | OvernightWorkerTest | aWaitIsNeverNegative | 0.001 | PASSED |
| 46 | OvernightWorkerTest | onlyTheOwnersBudgetMakesAStepWaitInsteadOfFailing | 0.0 | PASSED |
| 47 | OvernightWorkerTest | stopDuringTheRequestCancelsTheCallInFlightAndAQuickReEnableRevivesNothing | 0.008 | PASSED |
| 48 | OvernightWorkerTest | theClosingRunIsMarkedApartFromTheStepChain | 0.001 | PASSED |

Total: 48 — PASSED 48
Per class: MorningBriefTest 3, OvernightModuleTest 10, OvernightPolicyTest 10, OvernightRunnerTest 13, OvernightStoreTest 5, OvernightWorkerTest 7

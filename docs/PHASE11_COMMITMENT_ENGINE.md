# Phase 11: commitment and follow-up engine

Extends the Promises Tracker in place. One register (`promises.json`), one new state file
(`commitment_engine.json`: the owner's choices and search progress, never backed up). No new dependency, permission,
connector or learning store. All paths are under `app/src/main/java/org/ecangi/agent/iaaa/promises/` unless named.

## How a round works

`CommitmentWorker` (WorkManager, survives restart) → `CommitmentRuntime` (one round at a time, module lease, Stop) →
`CommitmentEngine.round`: search what is due → understand → compare with later messages → lifecycle → drafts →
alerts and briefing. A mail notification, a new chat message, or restored network brings the next round forward.
The model proposes; code accepts only exact quotes, known sources, proven speakers and dates with words behind them.

## Requirements

| Id | Before this branch | Now | Main test |
|---|---|---|---|
| P11-01 | Manual button, newest page only | `CommitmentMail`, `CommitmentWindows`, `CommitmentWorker` | `CommitmentMailTest`, `CommitmentWindowsTest` |
| P11-02 | Present for mail | Also chats, files, WhatsApp; wrong side can be turned | `CommitmentReaderTest`, `CommitmentOwnerTest` |
| P11-03 | Mail prompt only | `CommitmentReader`; measured on `CommitmentCorpus` | `CommitmentReaderTest`, exam `commitments` |
| P11-04 | OPEN, DONE, DISMISSED | 12 stages, versions, history: `CommitmentLifecycle` | `CommitmentLifecycleTest` |
| P11-05 | Missing | `CommitmentReconciler`, strong proof only | `CommitmentReconcilerTest` |
| P11-06 | Tomorrow, Friday, full dates | `CommitmentDetails`: any stated date, hour, zone, window, repeat | `CommitmentDetailsTest` |
| P11-07 | Rejected or flagged | CONDITIONAL with its exact condition | `CommitmentDetailsTest` |
| P11-08 | Missing | `CommitmentPriority`, each level with reasons | `CommitmentPriorityTest` |
| P11-09 | Manual reminder | `CommitmentNotices`, `CommitmentAlerts`, quiet hours | `CommitmentNoticesTest` |
| P11-10 | Missing | Day 1, 3 and 7, once each; snooze; six per alert | `CommitmentNoticesTest` |
| P11-11 | Source and quote on the row | Proof on every evidence change; file and mail open | `CommitmentTrackCodecTest`, `CommitmentDetailsViewTest` |
| P11-12 | Review flag | CONFIRMED is the owner's word only | `CommitmentReaderTest`, `CommitmentOwnerTest` |
| P11-13 | Missing | `CommitmentPeople`; same names shown, never joined | `CommitmentPeopleTest` |
| P11-14 | Missing | `CommitmentConflicts`, six kinds with advice | `CommitmentConflictsTest` |
| P11-15 | Missing | `CommitmentLinks`; circles refused | `CommitmentLinksTest` |
| P11-16 | Gmail | Gmail, chats, WhatsApp Business, files, calendar | `CommitmentChatsTest`, `CommitmentFilesTest`, `CommitmentWhatsAppTest` |
| P11-17 | Missing | `CommitmentBriefing`, daily, names unchecked sources | `CommitmentBriefingTest` |
| P11-18 | Missing | `CommitmentAnswers` through `commitments_query` | `CommitmentAnswersTest`, `CommitmentModuleTest` |
| P11-19 | Missing | `CommitmentDrafts`; the owner sends through Android's share sheet | `CommitmentDraftsTest` |
| P11-20 | Missing | `CommitmentLessons` writes to the existing `Lessons` store | `CommitmentLessonsTest` |
| P11-21 | Register backed up and sealed | The track travels inside the same rows | `CommitmentTrackCodecTest`, `CommitmentStateStoreTest` |
| P11-22 | Missing | The whole round without a request | `CommitmentEngineTest`, `CommitmentAcceptanceTest` (Android) |

## The owner's controls

Sources on or off; allowed folders and blocked folders (Android's folder picker, read only); search pace and alert pace
(30 minutes, 1 hour, 3 hours, twice a day, daily); briefing hour; days of notice; first search depth; escalation;
automatic update on strong proof; drafts; learning. A blocked folder that can no longer be recognised stops all file
reading.

A source switched off during a round, or folders chosen anew, end the work on it at once, also when it is switched on
again (`CommitmentConsent`). A folder inside a blocked one is closed whatever way it was picked (`CommitmentFolders`).
A file that cannot be read is tried six times over about a day, then counted as given up (`FileProgress`).
Only a statement in the waiting side's own words closes a commitment; a question or a quotation asks the owner.
Line numbers in the table below are those of 03117cb4.

## Limits to keep in view

- WhatsApp Business is read only when the owner opens a conversation: its access key is not stored by design.
- Android may delay background work. Nothing is lost; the round continues from its saved progress.
- A work mailbox needs the owner's approval on each use, so it is not read in the background.
- Scanned PDFs without text are not read here (OCR asks the owner first).
- The corpus was written by the author of this engine; an independent one is still needed.
- Predictive Intelligence is not on this branch: see "Predictive Intelligence" below.
- A record found in a file always waits for the owner's confirmation.
- `minimal-core-apk` needs reviewed Kover denominators for the new code; the floors themselves are met.

## Independent audit of 24 December 2026

Nine faults (A to I) were proven by tests that failed on the unchanged code, kept red on branch `phase11-audit-repro`.
Nine more (J to R) came from a second and a third reading and got their tests together with the fix. All are in
`CommitmentAuditTest`:

| Test | Fault before | Now |
|---|---|---|
| A, L | A moved date could make the whole register unreadable | Identity rests on what was first found (`CommitmentFound`); a body that cannot be read back is never written |
| B, N | A corrected side blocked every later mail search, or came back as a second commitment | The row is known under both sides |
| C | A third person in a conversation could close a commitment | Only the waiting side itself, by address |
| D | One text the model cannot answer blocked everything after it for good | `CommitmentTurns`: two tries, then message by message; only the impossible message is given up and counted |
| E | A conversation that could not be read once was never tried again | Two more looks at that stretch |
| F | "The last day of the month" became the 28th for ever | `CommitmentRounds` keeps the real day |
| G, M | The end of a long file or note was skipped without a word; sentences were cut between passages | Read on in the next rounds, reported as partial until done; passages overlap |
| H | A quiet day with WhatsApp produced an empty briefing | No briefing |
| I | A deeper first search chosen later was never made | The older weeks are added |
| J | An old message read late could undo a newer change or the owner's decision | Evidence order is respected |
| K | A refused suggestion came back | Remembered on the record |
| O, R | One broken source or one damaged or oversized file stopped the whole search | Each source and file stands alone |
| P | Accepting "done" on a monthly commitment ended it | The next month opens |
| Q | A date read later changed the identity of the record | It keeps what was first found |

`CommitmentPatience` ends a question the model never answers in a usable way after three tries (details, drafts), so it
does not cost money every hour.

`CommitmentLongRunTest` lives months of random use (finds, replies, decisions, restores, offline, senseless answers) and
checks after every round that nothing is lost, reopened, closed without the right proof, or given another identity.

## Self-check and self-correction

Every round ends with a check on the phone, without the network or the model (`CommitmentHealth`): contradictions inside
a record and a clock that ran ahead are repaired alone; a repair never closes, reopens or deletes. A failed search no
longer silences reminders and is tried again. What only the owner can solve is told once a day (notification 7013) and
is always shown in the settings and in `commitments_query` (`self_check`). `CommitmentTrust`: when the owner reopened at
least two of its last conclusions (one in five or more), it stops closing alone and asks; accepted conclusions earn that
back. It corrects its data and its caution. It does not rewrite its own code.

## Predictive Intelligence: duplicate alerts are real until integration handles them

Read on `integration-staging-predictive` @ 494c059b. `PredictiveSources.promises` reads the same `promises.json`,
`PredictiveScanPolicy` alerts on overdue and imminent cards, and `PredictiveNotification` (id 9062) keeps its own ledger.
This engine keeps its marks in `CommitmentTrack.alerts` and posts ids 7011 and 7012. Neither knows about the other, so a
late mail commitment with a proven date is announced twice once the owner has given Predictive its promise consent and
daily alert (both are off by default).

Condition for integration: `PredictiveSources` keeps commitments as cards and for overlaps with opportunities, but their
signals never enter `alertIds` while the `commitments` module is on. This engine alone announces commitments; Predictive
announces opportunities and overlaps. It needs a test with one late commitment and both workers run: one alert.

## Requirement to code to test

Code is under `app/src/main/java/org/ecangi/agent/iaaa/promises/`, tests under `app/src/test/java/org/ecangi/agent/iaaa/promises/`.
P11-11 opening, P11-22 on Android: `CommitmentDetailsViewTest`, `CommitmentAcceptanceTest`.

| Id | Requirement | Code | Tests |
|---|---|---|---|
| P11-01 | Automatic discovery | `CommitmentMail.kt:17`, `CommitmentWindows.kt:35`, `CommitmentWorker.kt:53`, `CommitmentWorker.kt:60` | `CommitmentMailTest`: thePastIsReadALittleEachRoundUntilItIsDone, aBusyStretchIsSplitAndAFailedOneStays, aReadConversationIsRecognisedUntilItGrows, oneMailboxFailingDoesNotHideTheOtherAndStopIsStop<br>`CommitmentWindowsTest`: theFirstSearchCoversThePastWithoutAGap, newTimeJoinsAWaitingStretchInsteadOfPilingUp, aBusyStretchIsHalvedDownToAFewMinutes<br>`PromiseSweepTest`: theStretchOfTimeIsPartOfBothSearches, aKnownConversationIsNotAskedAboutAgainAndANewOneIsHandedOver<br>`CommitmentWorkerTest`: androidWakesItAsOftenAsTheFasterPaceNeedsAndAtLeastHourly |
| P11-02 | Bidirectional tracking | `CommitmentReader.kt:59`, `CommitmentOwner.kt:75` | `CommitmentReaderTest`: aChatNoteInAnyOfHisLanguagesBecomesARecordWithItsExactWords, inventedWordsPeopleOrSourcesAreDropped, doubtQuestionsAndQuotedSpeechStayProposals, aFileAloneNeverProvesWhoAgreed, inATwoSidedConversationTheOneWhoMustActMustBeTheOneWhoSpoke, privateNumbersNeverReachTheModelAndPreferencesDo<br>`CommitmentOwnerTest`: everyPlainDecisionLandsOnItsOwnStage, aNewDateMovesTheDeadlineAndCountsAsPostponed, snoozeAndImportanceTouchNothingElse, aSuggestionChangesTheRecordOnlyWhenHeAcceptsIt, theWrongSideIsTurnedAndARepeatingOneOpensItsNextRound |
| P11-03 | Semantic understanding | `CommitmentReader.kt:91`, `CommitmentReader.kt:84` | `CommitmentReaderTest`: aChatNoteInAnyOfHisLanguagesBecomesARecordWithItsExactWords, inventedWordsPeopleOrSourcesAreDropped, doubtQuestionsAndQuotedSpeechStayProposals, aFileAloneNeverProvesWhoAgreed, inATwoSidedConversationTheOneWhoMustActMustBeTheOneWhoSpoke, privateNumbersNeverReachTheModelAndPreferencesDo |
| P11-04 | Lifecycle | `CommitmentTrack.kt:7`, `CommitmentLifecycle.kt:44` | `CommitmentLifecycleTest`: anOlderRowKeepsItsMeaningAndIsNotRewrittenAsConfirmed, evidenceNeedsAProofAndNeverReopensWhatIsFinished, aDatedCommitmentTurnsOverdueOnlyTheDayAfter, theNextRoundIsAlwaysInTheFuture, aLongHistoryKeepsItsBeginningAndItsNewestChanges<br>`CommitmentTrackTest`: allTwelveStagesExistAndOnlyThreeAreFinished, aNewTrackClaimsNothing |
| P11-05 | Reconciliation | `CommitmentReconciler.kt:87`, `CommitmentReconciler.kt:122` | `CommitmentReconcilerTest`: onlyTheSideThatWasWaitingCanCloseIt, withHisPolicyOffEverythingIsAQuestion, hisOwnWordToEagleSettlesBothSides, aReplyInventedWordsOldMessagesAndContradictionsChangeNothing, aNewDateNeedsItsWordsAndTheWaitingSide, aDisputeIsAlwaysPutToHimAndTheSameNewsIsNotReadTwice, aFinishedRoundOfARepeatingOneOpensTheNext, mailIsComparedOnlyWithTheSameMailboxAndPerson |
| P11-06 | Deadlines | `CommitmentDetails.kt:56`, `CommitmentDetails.kt:72` | `CommitmentDetailsTest`: aDateCountsOnlyWithTheWordsThatNameIt, anHourInAnotherZoneBecomesBeirutTime, aConditionMakesItConditionalUntilTheOwnerConfirms, windowsRepeatsAndLinksAreKeptAndHisOwnImportanceWins, aMissingAnswerLeavesTheRowForLaterAndTheQuestionCarriesNoAddress |
| P11-07 | Conditions | `CommitmentDetails.kt:42` | `CommitmentDetailsTest`: aDateCountsOnlyWithTheWordsThatNameIt, anHourInAnotherZoneBecomesBeirutTime, aConditionMakesItConditionalUntilTheOwnerConfirms, windowsRepeatsAndLinksAreKeptAndHisOwnImportanceWins, aMissingAnswerLeavesTheRowForLaterAndTheQuestionCarriesNoAddress |
| P11-08 | Priority | `CommitmentPriority.kt:22`, `CommitmentPriority.kt:32` | `CommitmentPriorityTest`: theOrderIsExplainedByFacts, eachReasonHasItsOwnFact, aLinkRaisesWhatOthersNeedAndMarksWhatWaits |
| P11-09 | Proactive follow-up | `CommitmentNotices.kt:24`, `CommitmentAlerts.kt:29` | `CommitmentNoticesTest`: oneMissedDateSpeaksThreeTimesAtMost, finishedSnoozedAndConditionalOnesAreSilent, newFindingsChangesAndLongSilenceAskForHim, aNewDateSpeaksAgainAndOldMarksAreDropped<br>`CommitmentAlertsTest`: everyLanguageSaysTheSameThingsWithTheSameSlots, theLockScreenTextHoldsNoNameOrSentence |
| P11-10 | Escalation | `CommitmentNotices.kt:52`, `CommitmentNotices.kt:59` | `CommitmentNoticesTest`: oneMissedDateSpeaksThreeTimesAtMost, finishedSnoozedAndConditionalOnesAreSilent, newFindingsChangesAndLongSilenceAskForHim, aNewDateSpeaksAgainAndOldMarksAreDropped |
| P11-11 | Evidence | `CommitmentTrack.kt:25`, `CommitmentTrackCodec.kt:50` | `CommitmentTrackCodecTest`: everyFieldSurvivesSavingAndReading, theEncryptedBackupSectionBringsBackEveryDetailAndKeepsLocalDecisions, aDamagedTrackIsRefusedNotGuessed, privateNumbersInTheTrackAreRefusedLikeThoseInThePromise, onlyMailMustNameAnAddress |
| P11-12 | Confidence | `CommitmentTrack.kt:18`, `CommitmentReader.kt:68` | `CommitmentReaderTest`: aChatNoteInAnyOfHisLanguagesBecomesARecordWithItsExactWords, inventedWordsPeopleOrSourcesAreDropped, doubtQuestionsAndQuotedSpeechStayProposals, aFileAloneNeverProvesWhoAgreed, inATwoSidedConversationTheOneWhoMustActMustBeTheOneWhoSpoke, privateNumbersNeverReachTheModelAndPreferencesDo<br>`CommitmentTrackTest`: allTwelveStagesExistAndOnlyThreeAreFinished, aNewTrackClaimsNothing |
| P11-13 | Relationships | `CommitmentPeople.kt:19`, `CommitmentPeople.kt:23` | `CommitmentPeopleTest`: oneAddressIsOnePersonAndASharedNameIsNot, aBareNameBelongsToItsOwnSource, searchFindsNameOrAddressAndForgetsWhatWasNotACommitment |
| P11-14 | Conflicts | `CommitmentConflicts.kt:31` | `CommitmentConflictsTest`: twoThingsInOneHourAndACrowdedDay, theCalendarClashesOnlyInsideTheEvent, aNeedThatComesTooLateOrFellThrough, theSamePromiseToTwoPeopleAndNothingFromUnconfirmedOnes, everyKindHasAdviceAndAStableKey |
| P11-15 | Dependencies | `CommitmentLinks.kt:31`, `CommitmentLinks.kt:19` | `CommitmentLinksTest`: whatWaitsIsFoundThroughTheWholeChain, aCircleAnUnknownIdAndItselfAreRefused, finishingOneFreesTheNextAndACancelledOneBreaksIt |
| P11-16 | Cross-channel | `CommitmentChats.kt:13`, `CommitmentFiles.kt:30`, `CommitmentWhatsApp.kt:22`, `CommitmentPhone.kt:64` | `CommitmentChatsTest`: onlyHisOwnNewWordsAreRead, aLongBacklogIsReadInOrderOverSeveralRounds, manySmallConversationsAreFinishedInTurns<br>`CommitmentFilesTest`: onlyAllowedFoldersAndNeverABlockedOneInside, withNoFolderNothingIsReadAndALostPermissionIsNotAnEmptyFolder, aBlockedFolderThatCannotBeRecognisedStopsTheReading, aFileIsReadOncePerVersion<br>`CommitmentWhatsAppTest`: aFailedSendIsNoCommitmentAndTheOrderIsTime, twoBusinessNumbersNeverShareAnAccount<br>`CommitmentPhoneTest`: anEventIsReadInBeirutTimeAndAnAllDayOneTakesNoHour |
| P11-17 | Briefing | `CommitmentBriefing.kt:26`, `CommitmentBriefing.kt:32` | `CommitmentBriefingTest`: oncePerDayFromHisHourOn, everythingHasItsPlaceAndAGapIsNamed<br>`CommitmentWordingTest`: aQuotedSentenceIsNeverExpandedAsAFormat, everyKindHasItsOwnWords, theBriefingNamesWhatWasNotChecked |
| P11-18 | Queries | `CommitmentAnswers.kt:25`, `CommitmentModule.kt:47` | `CommitmentAnswersTest`: eachQuestionGetsExactlyItsCommitments, evidenceHistoryAndUncheckedSourcesAreAlwaysThere<br>`CommitmentModuleTest`: theChatAnswersFromTheRegister, aDecisionNeedsAKnownActionADateWhenItMovesAndARealId, itStartsAndStopsWithItsSwitchAndHasNoToolThatSends, aPageOrMessageCanNeitherReadNorDecide |
| P11-19 | Suggested actions | `CommitmentDrafts.kt:11`, `CommitmentDrafts.kt:28` | `CommitmentDraftsTest`: onlyLateThingsOwedToHimGetADraftOnce, aDraftIsShortAndHoldsNoPrivateNumberAndTheAddressIsNotSent |
| P11-20 | Learning | `CommitmentLessons.kt:23`, `CommitmentRuntime.kt:106` | `CommitmentLessonsTest`: onlyCorrectionsAboutReadingTeachSomething, hisRulesAndTheseCorrectionsAreUsedButNotOtherGuesses, theNoteStaysSmall |
| P11-21 | Persistence and governance | `PromiseStore.kt:79`, `CommitmentStateStore.kt:19`, `PromisePublication.kt:38` | `CommitmentTrackCodecTest`: everyFieldSurvivesSavingAndReading, theEncryptedBackupSectionBringsBackEveryDetailAndKeepsLocalDecisions, aDamagedTrackIsRefusedNotGuessed, privateNumbersInTheTrackAreRefusedLikeThoseInThePromise, onlyMailMustNameAnAddress<br>`CommitmentStateStoreTest`: aFreshPhoneStartsAutomaticAndChangesAreKept, unreadableChoicesKeepItOffInsteadOfGuessing<br>`CommitmentRuntimeTest`: switchingItOffAndOnAgainEndsTheOldRoundForGood, itDoesNotDependOnTheMailConnectorAndStopEndsIt<br>`CommitmentMergeTest`: aDecisionTakenMeanwhileIsNeverOverwritten, anUnsafeResultIsNotKept, theSameSentenceIsAddedOnceWhateverItsState |
| P11-22 | Autonomous operation | `CommitmentEngine.kt:19`, `CommitmentRuntime.kt:54` | `CommitmentEngineTest`: fromDiscoveryToClosureWithoutOneRequest, newMailIsComparedAloneAndItsRealTimeIsKept, offlineNothingIsLostAndRemindersGoOn, aModelFailureInTheMiddleIsRepeatedWithoutDuplicates, aBusyMailboxMovesForwardThoughOneRoundCannotReadItAll, stopDuringAnAnswerWritesNothing, hisDecisionTakenWhileTheModelThinksWins, switchedOffReadsNothingAndEachSourceObeysItsOwnSwitch, hisPacesAreKeptAndARefusedAlertIsTriedAgain, draftsAndConflictsArePreparedOnceAndNothingIsSent, anOpenedBusinessConversationIsReadAtOnce, manyArrivalsDoNotMeanManySearches<br>`CommitmentSearchTest`: everyUnreadRowGetsItsDetailsInBoundedBatches, aFileIsReadForNewCommitmentsButNeverClosesOne, hisPreferencesAreUsedOnlyWhileLearningIsOn<br>`CommitmentWorkTest`: aRoundAsksOnlySoManyQuestions, afterStopEveryStepIsRefused, aCommitmentCanNeverDisappear, aWrongAnswerIsMissedNotFatal |

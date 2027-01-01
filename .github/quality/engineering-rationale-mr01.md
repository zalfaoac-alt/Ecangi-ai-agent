# Engineering rationale: MR-01, recovery from a lost key (measured Kover denominator, Detekt only tightened)

GPT's final corrective order MR-01 on 7176d2d and the tests of GPT's audit branch at cfe4c314, with Advanced Learning AL-01
(be7abaa1) as reconciled in e5f34c02. Design and evidence:
docs/MEMORY_RECOVERY.md. No threshold lowered, no rule disabled, no exclusion, suppression or ignored test added.

Measured by the official gate, run 51439504118 on e12a3d153b06374ea649bbe9557fd853cb61dd58, which stopped only because the
denominators were still those of the previous floor. Artifact quality-ratchet-evidence id 17709115226,
sha256:5d1e7c53381ea50ac7c29d9e9aff0ca71247279d8a2ad478f41416a325c83608.
detekt.xml fa99b340ce9c6ef46166fdb6c672def214efb0bff5c7f974c66befc4471e4b1d
reportDebug.xml ff28b6cfcdac0e15b219971019965746d20fde883b6c91e23126de8e623eeb49

| Measure | Floor of 7176d2d | Floor of AL-01 (be7abaa1) | New floor |
| --- | --- | --- | --- |
| Kover :app LINE | 20757/29592 (70.1440%) | 20793/29623 (70.1921%) | 21081/29801 (70.7392%) |
| Kover :app BRANCH | 19289/31827 (60.6058%) | 19315/31843 (60.6570%) | 19580/32035 (61.1206%) |
| Detekt total | 6684 | 6684 | 6680 (no rule higher) |

Integer check new_covered x old_total >= old_covered x new_total holds against both floors for LINE and BRANCH.

Existing assertions that changed, each because an audit finding orders the opposite:
- RecoveryKeyringTest and MemoryRecoveryDeviceTest required the backup key to stay the same after a passphrase was
  replaced. GPT's replacementDoesNotLetAnOlderCredentialDecryptFutureRecords requires a new key; they now assert that.
- LearningRestoreRowsTest, ExperienceStoreTest and ExperienceCodecTest required a day known to both sides to stay as it
  was. GPT's twoIndependentSameDayObservationsSurviveMerge requires both; the higher of each count is kept.
- BackupRunTest's fixture lacked the summary's "covered" field, which the restore refuses and the backup now refuses too.
- GptRecoveryAdversarialTest: wildcard import written out and long lines wrapped; every assertion is GPT's own.
- test-memory-transfer.sh: "! grep" does not stop a script under set -e; the three such checks now do.

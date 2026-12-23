# Engineering rationale: MR-01, recovery from a lost key (measured Kover denominator, Detekt only tightened)

GPT's final corrective order MR-01 on 7176d2d and the tests of GPT's audit branch at cfe4c314, with Advanced Learning AL-01
(be7abaa1) as reconciled in e5f34c02. Design and evidence:
docs/MEMORY_RECOVERY.md. No threshold lowered, no rule disabled, no exclusion, suppression or ignored test added.

Measured by the official gate, run 51434594853 on 82c0ee3e1296c24fec1447e278222c271b3e4ae9, which stopped only because the
denominators were still those of the previous floor. Artifact quality-ratchet-evidence id 17707110002,
sha256:3c4ede1fd01ebc8102c7730eb4c6e711e2d5ddedf441a41ad648a7118d8729b4.
detekt.xml 978941c000d61af675a644a630e4f17c77ab2dd40c1040591a2ab7703fb9c5d3
reportDebug.xml 6b0bf0beddd422562662b4c21cb1e3b5b563b9fb80bef674065226a418bd1395

| Measure | Floor of 7176d2d | Floor of AL-01 (be7abaa1) | New floor |
| --- | --- | --- | --- |
| Kover :app LINE | 20757/29592 (70.1440%) | 20793/29623 (70.1921%) | 21077/29796 (70.7377%) |
| Kover :app BRANCH | 19289/31827 (60.6058%) | 19315/31843 (60.6570%) | 19579/32035 (61.1175%) |
| Detekt total | 6684 | 6684 | 6680 (no rule higher) |

Integer check new_covered x old_total >= old_covered x new_total, against 7176d2d: LINE 623710584 >= 618475572; BRANCH
623140833 >= 617923115. Against be7abaa1: LINE 624363971 >= 619548228; BRANCH 623454097 >= 618756025.

Existing assertions that changed, each because an audit finding orders the opposite:
- RecoveryKeyringTest and MemoryRecoveryDeviceTest required the backup key to stay the same after a passphrase was
  replaced. GPT's replacementDoesNotLetAnOlderCredentialDecryptFutureRecords requires a new key; they now assert that.
- LearningRestoreRowsTest, ExperienceStoreTest and ExperienceCodecTest required a day known to both sides to stay as it
  was. GPT's twoIndependentSameDayObservationsSurviveMerge requires both; the higher of each count is kept.
- BackupRunTest's fixture lacked the summary's "covered" field, which the restore refuses and the backup now refuses too.
- GptRecoveryAdversarialTest: wildcard import written out and long lines wrapped; every assertion is GPT's own.
- test-memory-transfer.sh: "! grep" does not stop a script under set -e; the three such checks now do.

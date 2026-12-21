# Eagle Phase 10 Overnight — evidence package (evidence only)

Candidate (frozen): bcfa885538ac7dbc1e07431eb5e9810d903198da on branch phase10-overnight (code head d16ef6cb1fb480cbde921c19855436d0fed16c32).
Assembled 2026-12-21 by Claude. No code change, no test rerun, no merge, no release, no APK publication, no self-acceptance.
This branch is an orphan commit holding evidence files only (no workflows, so it triggers no CI).

| Item asked | Where |
|---|---|
| 1. Original final report | 0_EAGLE_P10_OVERNIGHT_FINAL_EVIDENCE_2026-12-21.md |
| 2. Raw JUnit / Kover / Detekt originals, run numbers, hashes | 1_raw_quality_evidence/ (original artifact zips byte-for-byte + extracted FINAL_detekt.xml, FINAL_reportDebug.xml) and 2_junit_ALL_447_files_SHA256_manifest_run50776502795.txt |
| 3. The 48 Phase 10 test results | 2_PHASE10_48_TESTS_RESULTS.md + 2_junit_phase10/ (6 original XML files) |
| 4. DeepSeek official pricing + SpendMeter cost evidence | 3_cost_evidence/ |

Runs on bcfa8855: Minimal Core 50776502795 (job 156691853373) SUCCESS; Quality Gate 50776502821 SUCCESS; Emulator UI Tests 50776502337 — API 34 SUCCESS, API 35 attempt 1 FAIL (ScheduleDeliveryAndroidTest Doze, outside Phase 10, root cause NOT VERIFIED), attempt 2 SUCCESS.
Artifacts: 17426094887 quality-ratchet-evidence, 17426483829 junit-reports (both run 50776502795); 17425493593 floor measurement (run 50774873170).
JUnit: 2471 tests, 0 failures, 0 errors, 1 skipped; Phase 10: 48/48 PASSED. Kover :app LINE 15345/22363, BRANCH 14572/24683. Detekt 6300 findings, canonical hash d8487d4e5460422738297be88421bb2f8743106082777a99f0e7f98140262342.

## SHA-256 of every file in this package
a04dca2b1eeb045800596951732ce34321b614c212b206fe0a3ad2d89c9f2a87  0_EAGLE_P10_OVERNIGHT_FINAL_EVIDENCE_2026-12-21.md
c3e88047d4e31e430784145625c9646b71cfe5e55d189295f1052ad0e1cd7822  1_raw_quality_evidence/FINAL_detekt.xml
7fa3263f22fe636003ddd310b630cba973daf405bc1374f66171c47ca331f40d  1_raw_quality_evidence/FINAL_reportDebug.xml
7ed48e696d70e44caf98d8d1a2f4ccdb0ae5ec073ce20fdbcd495c11fca928da  1_raw_quality_evidence/SHA256SUMS.txt
fa025594a19a53176128a1b7b3ef15a2e5d186098e77dde8ee4c36c8ce49f591  1_raw_quality_evidence/artifact17425493593_quality-ratchet-evidence_floor-measurement_run50774873170.zip
065ed6c540d996881dc4e09699096b11a52926b2910ec4fc28b102d6e84069d0  1_raw_quality_evidence/artifact17426094887_quality-ratchet-evidence_FINAL_run50776502795.zip
5fcd02f84b14839eaa99e14f665079ee63cbbb557579e74d92c5c1a573aea46c  1_raw_quality_evidence/artifact17426483829_junit-reports_FINAL_run50776502795.zip
14e3e17fa99931e7e9016294deb1f9d611ff1bcadcf79271ff9e2951a47c4f58  2_PHASE10_48_TESTS_RESULTS.md
280b3e610e48a41daa1dc20fac1ab593b1a306b12af6bc4109676ffe737608fd  2_junit_ALL_447_files_SHA256_manifest_run50776502795.txt
07e08462f07950e5e8a47870f1d704d76528290a42373e6955c36dec65413927  2_junit_phase10/SHA256SUMS.txt
8f5de3afe5e3c6eea2cedec3a72af006f486e7cd064a95c94866fb1c23e8c619  2_junit_phase10/TEST-org.ecangi.agent.iaaa.overnight.MorningBriefTest.xml
bf1eb50b8c4b149eab8d6edf16170f195b5a1cf39cfca28cabed1f276f879bfb  2_junit_phase10/TEST-org.ecangi.agent.iaaa.overnight.OvernightModuleTest.xml
0c0f8157799142b7b4f58f683de12d4bfd8eaa5602106672c7653a7613fb8535  2_junit_phase10/TEST-org.ecangi.agent.iaaa.overnight.OvernightPolicyTest.xml
8763020acfb5ae0f423032ccbaeeaf183038a1e43612e2b77ef2a99dd9b05029  2_junit_phase10/TEST-org.ecangi.agent.iaaa.overnight.OvernightRunnerTest.xml
109aac4095b5b6dd54ab7398c89484e3e8a20b8ffad0c54797e1e22db3ec5e3d  2_junit_phase10/TEST-org.ecangi.agent.iaaa.overnight.OvernightStoreTest.xml
eb517315ebebcaad7b9d9c188aaa9ff232a4a109f0bc8b56d196f698d3a44362  2_junit_phase10/TEST-org.ecangi.agent.iaaa.overnight.OvernightWorkerTest.xml
ac25a89205187bc1d3e94cba47351dbb91254ab5cea34f60c19919f35d785ade  3_cost_evidence/COST_EVIDENCE.md
6e125bc1b2492bb43c6b0457339500964e2023c845b162962ebf1f3cd6b201f3  3_cost_evidence/deepseek_pricing_page_raw_2026-12-21.html
44345da0aaefb5687c67631b6047b8ab9e63a1ce040ae5f93f203215d6c27bd7  3_cost_evidence/deepseek_pricing_page_text_2026-12-21.txt
11bde46bb9f4427d1515f4d2f79183748c4b52191c5de86d2397cdfda3b6394f  3_cost_evidence/source_at_bcfa8855/MorningBrief.kt
d835644a7da4cce47ca51ef096dc4e55d43585bd20ddf210a9bcc64845393a72  3_cost_evidence/source_at_bcfa8855/OvernightModule.kt
367e74201332be2ee263252bbfc93457fdf65d358e5dc5b52a1b82bc821881ee  3_cost_evidence/source_at_bcfa8855/OvernightRunner.kt
dc66bd7e85acb6e774986794fa92ee759cc5e401dff151d657136d9a9686961c  3_cost_evidence/source_at_bcfa8855/SpendMeter.kt

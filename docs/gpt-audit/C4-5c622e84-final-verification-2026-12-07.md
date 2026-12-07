# EAGLE — C4 final candidate evidence review — 2026-12-07
Candidate 5c622e847d38c4581143a1d012b7b6eaa05fb677; recovery restore/gpt-c4-candidate-5c622e84 independently compared identical. Claude branch resolved to candidate. Dot unchanged at e484e2d3d9aa0680ecf2b928d9df361d8fa36dbc.

## Independent evidence
Original ZIPs downloaded, CRC clean, SHA-256 computed and matched GitHub metadata. JUnit testcase elements parsed.
| Environment | Run | Artifact | Passed | Fail/error | Skipped |
|---|---|---|---:|---:|---:|
| JVM | 47772670241 | 16039437180 | 1469 | 0 | 1 |
| API34 | 47773490070 | 16039617413 | 87 | 0 | 0 |
| API35 | 47773490070 | 16039966300 | 87 | 0 | 0 |
Total 1643 passed, 1 skipped (EagleExamTest.realAgentAgainstTheSpecification). JVM 1470 total.
ZIP SHA-256:
- JVM 36629aa93168a94e7d983c441978a80faf470b346f5a2025dc426b44da60fabe
- API34 51f2df216d56ae985c723eb2bf48f49480c51aae8250463807ad2c7b96a93775
- API35 2e3d1e8e9b758e64dccee714c3edd7ee598a0055c10714e60c159ba5850a5dd0
XML SHA-256 (JVM 273 files concatenated in sorted archive path order, one XML per API):
- JVM 13bf3830c5d78f49200cf11344a39ffe4c149f4ae36b308e87629d76709b210e
- API34 f4a51aeb0100cfafb1a295b1542b975ced90a0b690ec2110be94db5ccbf483da
- API35 7584cabedb2c7dcb4c9836727cdad2bdf8945beb43c0042d7caffa1314c70d8c
Artifact expiry: JVM 2027-03-07T07:32:44Z, API34 2026-12-21T07:51:10Z, API35 2026-12-21T07:48:07Z. Original ZIP bytes remain subject to Actions retention; no Drive upload.

C4GovernanceTest 12, VaultInstallerTest 3, DeepMemoryRecallTest 3, KnowledgeAuthorityTest 2, MemoryRestoreVerificationTest 1, VaultQuarantineTest 2, C4GovernanceDeviceTest 4 each API: 31 passed.
Quality Gate 47772829476 job 146473044215 all five checks successful, including file matching, 300-line limit, test count, Android backup disabled, synthetic evidence gate checks.

## Delta and split
e3644a65..5c622e84: three commits, 24 files (15 production, nine test including one device). fc2fa500..5c622e84: one commit, 11 files (six production, five test). VaultState and VaultInstaller bodies moved byte-for-byte (trimmed outer whitespace and excluded package/import header). DeepMemory recall/derivation helpers moved to extension functions, constants visibility widened to internal. MemoryBackup.writeVerified moved to MemoryBackupSlots with qualified names and adjusted receiver references. Reviewed move patches, successful JVM/device compilation and tests; no comprehensive independent reference scan or complete C4 functional audit claimed.
Shared changes in C4 delta versus Dot changes since historical common baseline 087b11a2: ActionPolicy.kt, IAAACore.kt, MemoryBackup.kt, MemoryTools.kt, ActionPolicyTest.kt. This is overlapping file list, not demonstrated merge conflicts.

Decision: final test evidence VERIFIED. Claude may complete remaining reference/wiring check and closing report without new permission. C4 remains IN_PROGRESS until independent functional acceptance; no redundant runs on unchanged SHA required merely for reporting. Preserve original history and attribution. C1-C3 CLOSED, C5-C7 LOCKED, D track unchanged, RELEASE NO-GO. No implementation changes, merge, signing or APK publishing.

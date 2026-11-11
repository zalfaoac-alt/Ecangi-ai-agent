# SOVEREIGN QUALITY GATE CHARTER V2

Status: PROPOSED — PENDING CI VERIFICATION
Project: Ignacio AI Agent
Branch: native-android-rebuild-v1
Date: 2026-11-11

## Mandatory Enforcement
Every build must pass the Sovereign Quality Gate. A failed mandatory check blocks APK publication. No bypass, skipped test, or missing evidence may be treated as successful validation.

## Required Checks
- P1 — Source and configuration validation
- P2 — Preflight and dependency verification
- P3 — Kotlin compilation
- P4 — Unit tests and JaCoCo coverage enforcement
- P5 — Recovery and regression verification
- P6 — Diagnostics and build artifact verification
- P7 — Mutation testing: planned, not implemented in this workflow

## Coverage Policy
Minimum JaCoCo instruction coverage: **70%**. Coverage below 70%, missing coverage XML, or zero measured instructions must fail the gate. Coverage failures must identify uncovered classes. No APK may be published after a coverage failure.

## Unit Test Policy
Zero executed tests, one or more failed tests, or one or more skipped tests must fail the gate.

## Negative Test Verification
An intentional failing test must be rejected by CI with a failure attributable to the expected assertion. The intentional defect must remain until negative-run evidence is reviewed, then be removed before a production build.

## Artifact Integrity
APK creation is permitted only after implemented mandatory checks succeed. SHA-256 evidence must be retained. CI success does not certify physical-device operation.

## Change Control
Repository changes require owner authorization. This charter does not authorize subsequent modifications.

## Acceptance Criteria
- Successful clean CI run after removing the intentional negative test
- JaCoCo instruction coverage >=70%
- Zero failed or skipped JUnit tests
- Proven rejection of intentional negative test
- APK artifact and SHA-256 evidence
- No bypassed mandatory checks

Until evidence is verified, V2 is not production-certified.

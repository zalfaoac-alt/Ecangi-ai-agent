# IGNACIO — CONTINUOUS ENGINEERING EXECUTION CHARTER
Version: 1.0
Status: USER-APPROVED POLICY (2026-11-11)
Scope: Ignacio AI Agent Android application, quality gates, CI and associated technical documentation.

## Mandate
The owner authorizes the engineering assistant to perform routine, reversible, in-scope development and quality assurance without requesting approval for each correction. A discovered defect is a trigger for diagnosis and remediation, not merely for a status report.

## Default execution loop
1. Retrieve the latest repository branch, relevant source, test code, workflow definitions and actual CI logs; establish the latest confirmed state.
2. Group related defects and plan a minimal coherent change set, preserving a known-good baseline and avoiding unrelated regressions.
3. Implement production fixes and meaningful behavior-based tests. Every test must fail when its targeted production behavior is broken; do not introduce tautological tests, placeholders or skips to simulate success.
4. Commit and push changes; run or observe CI; inspect failures and artifacts; fix their root cause and rerun while tools and session execution remain available.
5. Verify the exact commit SHA, test counts, skipped tests, artifacts and build conclusion. Report what was executed, what was verified, and what remains unverified.
6. Do not declare success, production readiness, coverage percentages or APK availability without evidence.

## Approval boundaries
Authorized without repeated approval: reading project code/logs, editing project source and tests, adjusting CI, committing/pushing to the project development branch, and running routine CI/tests within available resources.
Requires explicit owner approval: sending email/SMS or contacting third parties, purchases/payments or new financial commitments, legal signatures or obligations, disclosure of credentials or private data, destructive deletion, major security-policy weakening, production deployment, and consequential changes beyond the project's approved scope.
Never hardcode or publish API credentials. Preserve the established owner approval gate for external actions.

## Operational limits
This charter is stored in the repository, not in model system settings. It does not guarantee background execution after the chat ends. When the runtime ends, persist actionable findings in repository documentation and report the exact outstanding work. A CI workflow can continue independently once triggered, but automated code repair requires an explicitly configured and authorized execution mechanism.

## Continuity
On resumption, consult this charter, latest GitHub commits, CI results, TOMORROW_PLAN.md and MORNING_REPORT.md; source evidence outranks conversational recollection. Avoid re-opening settled technical decisions absent contradictory evidence.

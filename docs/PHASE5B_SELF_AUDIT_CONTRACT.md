# Phase 5B — Comprehensive Autonomous Self-Audit
Status: architecture checkpoint; implementation pending.
Baseline: b1c2aebbaaacc413a561f25ef06bd7851218c363.
Preserve Phase 5A incident rules, frozen tests and existing health UI. Do not modify concurrent memory or voice branches.

## Coverage contract
Maintain a versioned registry of components, capabilities, owners, probes, dependencies and evidence requirements. Inventory actual source and runtime entry points before claiming coverage. Every component must be registered; missing probes are explicit coverage gaps and block final acceptance. Include understanding, reasoning, planning, memory, research/citations, calculations, execution/approval, voice, images, documents, UI, network/providers, performance/resources, security/privacy, storage, backups/restore, updates/signing, and diagnostics itself. New modules require registry and tests in CI. Coverage of registered components is not proof of detection of all unknown defects.

## Execution
Extend existing HealthDialog with comprehensive audit and deterministic chat command; no model-generated substitute for probe execution. Support startup, periodic, on-demand, post-update and post-repair checks. Use bounded concurrency, cancellation, time budgets and local read-only probes by default. No external transmission, real consequential actions, destructive tests or paid calls without explicit approval. Use isolated synthetic fixtures for invasive checks. Provider-dependent and physical-device checks must report unavailable when prerequisites are missing.

## Evidence
Per probe: stable ID, component, build, timestamp, duration, expected/observed, evidence reference, severity, status PASS/FAIL/UNKNOWN/NOT_TESTED, reason, remediation recommendation. Separate confirmed defect from hypothesis. A failed or skipped probe never implies health. Overall status must expose incomplete coverage. Sanitize and protect reports; no credentials or raw private content. Preserve incident history, deduplication and verified resolution semantics. Self-audit runner must detect missing probes, exceptions, timeouts, stale results and incomplete runs; independent CI tests validate the runner.

## Milestones
B0 inventory and baseline; B1 registry and runner with coverage gates; B2 deterministic probes and synthetic fault injection; B3 health UI and chat entry point; B4 voice/memory adapter contracts and integration after their branches are accepted; B5 independent holdouts, resource measurements, CI, APK and physical-device verification. No production merge without owner approval. Report exact SHAs and evidence, not inferred success.

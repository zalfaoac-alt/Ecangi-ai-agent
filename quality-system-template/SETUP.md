# Setup

1. Copy `quality-gate.yml.example` to `.github/workflows/quality-gate.yml`.
2. Replace `:app` with your Android module and confirm JDK/SDK versions.
3. Copy the test template into your source test package and replace assertions with behavior-based tests.
4. Add mock HTTP and in-memory database tests; add emulator tests on a dedicated runner.
5. Require the workflow status check on protected branches and run a deliberate mutation test before trusting the gate.

Do not mark skipped tests as passing coverage.

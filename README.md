# IGNACE AI AGENT — Core V0.2

## Overview

`agent_core.py` reads local `tasks.json` and/or open GitHub Issues with label `ai-agent`; sends tasks to Groq Chat Completions with strict JSON Schema; saves reviewable drafts inside `generated/`; records deduplicated state in `task_state.json`; writes `execution_log.txt`. It never executes or deploys model-generated code.

`--probe` sends a small, real Groq request and, only after a successful HTTP 200 response with validated structured content, prints and persists `GROQ_API_OK` and `PROBE_SUCCESS`.

## GitHub setup

1. Upload all files to the repository's default branch, keeping `.github/workflows/agent.yml` and `tests/test_agent_core.py` paths unchanged.
2. In GitHub, open **Settings → Secrets and variables → Actions → New repository secret**. Name the secret `GROQ_API_KEY` and paste your secret value. Do not commit the key or include it in tasks.
3. In repository **Settings → Actions → General → Workflow permissions**, choose **Read and write permissions** if available, so the runner can persist changes. Branch protection can still prevent pushes.
4. Open **Actions → IGNACE AI Agent Core V0.2 → Run workflow**, choose **probe**, and press **Run workflow**.
5. Open the run's **Probe Groq or execute tasks** step. Confirm `GROQ_API_OK` and `PROBE_SUCCESS`. Download the `ignace-agent-*` artifact and inspect `execution_log.txt`. A passing unit test alone does not establish an external connection.
6. Run again with **run** to process `tasks.json` and open issues with label `ai-agent`. Generated drafts require human review.

**Permissions and caveats:** The workflow uses `contents: write` and `issues: read`; scheduled runs use `run` automatically, twice per day at 08:17/20:17 UTC. A GitHub bot commit may be blocked by branch rules, even when an API call succeeds; in that case use the uploaded Actions artifact to inspect the log. Free quotas depend on GitHub and Groq account limits.

## Local development

```bash
python -m pip install -r requirements.txt
python -m unittest discover -s tests -v
python agent_core.py --probe
python agent_core.py --source local
```

Set `GROQ_API_KEY` as an environment variable before `--probe` or `--source`. For Issues, also set `GITHUB_TOKEN` and `GITHUB_REPOSITORY`. Supported source values: `local`, `issues`, `all` (default).

## Files

- `agent_core.py` — API and task engine
- `.github/workflows/agent.yml` — cloud workflow with selectable probe/run
- `tests/test_agent_core.py` — 10 offline tests using mocked API responses
- `tasks.json` — sample task
- `task_state.json` — durable deduplication state
- `execution_log.txt` — append-only UTC log
- `generated/` — sandbox for suggested text/code; never executed


<!-- Android CI retrigger: Ultimate Brain integration verification, 2026-11-09. No application code changes. -->

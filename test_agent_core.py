"""Offline regression suite for ECANGI Core V0.3 (no API network calls)."""

import io
import json
import logging
import tempfile
import unittest
from pathlib import Path
from unittest.mock import Mock, patch

import requests

import agent_core as core


class AgentCoreTests(unittest.TestCase):
    def setUp(self):
        self.tempdir = tempfile.TemporaryDirectory()
        self.addCleanup(self.tempdir.cleanup)
        root = Path(self.tempdir.name)
        for name, value in (
            ("ROOT", root),
            ("TASKS_FILE", root / "tasks.json"),
            ("STATE_FILE", root / "task_state.json"),
            ("LOG_FILE", root / "execution_log.txt"),
            ("OUTPUTS_DIR", root / "generated"),
            ("MAX_TASKS", 2),
            ("MAX_ATTEMPTS", 3),
        ):
            handle = patch.object(core, name, value)
            handle.start()
            self.addCleanup(handle.stop)
        self.root = root
        self.local_data = [{"id": "abc", "title": "Draft", "description": "Produce a draft"}]
        (root / "tasks.json").write_text(json.dumps(self.local_data), encoding="utf-8")
        core.setup_logging()
        for handler in core.LOGGER.handlers:
            if type(handler) is logging.StreamHandler:
                handler.setStream(io.StringIO())
        self.addCleanup(self.close_logger)

    def close_logger(self):
        for handler in core.LOGGER.handlers[:]:
            core.LOGGER.removeHandler(handler)
            handler.close()

    @staticmethod
    def draft(path="code/demo.py"):
        return {"summary": "Draft", "files": [{"path": path, "content": "print('test')\n"}],
                "review_notes": ["Review needed"]}

    @staticmethod
    def issue(number, label="ai-agent", author="zalfaoac-alt", body="Create a plan"):
        return {
            "number": number, "title": f"Issue {number}", "body": body,
            "user": {"login": author}, "labels": [{"name": label}],
        }

    def test_local_task_digest_compatibility(self):
        task = core.local_tasks()[0]
        self.assertEqual(task.key, "local:abc")
        import hashlib
        expected = hashlib.sha256(json.dumps(["Draft", "Produce a draft"],
                                             ensure_ascii=False).encode()).hexdigest()
        self.assertEqual(task.digest, expected)

    def test_end_to_end_local_deduplication(self):
        with patch.dict("os.environ", {"GROQ_API_KEY": "mock-key"}), patch.object(
            core, "groq_completion", return_value=self.draft()
        ) as mocked:
            with requests.Session() as session:
                self.assertEqual(core.run_tasks(session, "local"), 0)
                self.assertEqual(core.run_tasks(session, "local"), 0)
        self.assertEqual(mocked.call_count, 1)
        state = json.loads(core.STATE_FILE.read_text())
        self.assertEqual(state["local:abc"]["status"], "generated_pending_review")
        base = self.root / state["local:abc"]["output_dir"]
        self.assertTrue((base / "result.json").is_file())
        self.assertEqual((base / "code/demo.py").read_text(), "print('test')\n")

    def test_previous_version_state_deduplicates(self):
        task = core.local_tasks()[0]
        output = core.OUTPUTS_DIR / "legacy" / task.digest[:12]
        output.mkdir(parents=True)
        (output / "result.json").write_text("{}", encoding="utf-8")
        core.atomic_json(core.STATE_FILE, {
            task.key: {"status": "generated_pending_review", "digest": task.digest,
                       "output_dir": str(output.relative_to(self.root))}
        })
        with patch.object(core, "groq_completion") as mocked:
            with requests.Session() as session:
                self.assertEqual(core.run_tasks(session, "local"), 0)
        mocked.assert_not_called()

    def test_changed_task_reprocesses(self):
        with patch.dict("os.environ", {"GROQ_API_KEY": "mock-key"}), patch.object(
            core, "groq_completion", return_value=self.draft()
        ) as mocked:
            with requests.Session() as session:
                core.run_tasks(session, "local")
                core.TASKS_FILE.write_text(json.dumps([
                    {"id": "abc", "title": "Draft", "description": "Changed"}
                ]), encoding="utf-8")
                core.run_tasks(session, "local")
        self.assertEqual(mocked.call_count, 2)

    def test_groq_request_uses_strict_schema_and_only_logs_success(self):
        response = Mock(status_code=200)
        response.json.return_value = {
            "id": "chatcmpl-verified",
            "choices": [{"finish_reason": "stop", "message": {"content": json.dumps({
                "summary": "OK", "files": [], "review_notes": []
            })}}],
        }
        session = Mock(post=Mock(return_value=response))
        result = core.groq_completion(session, "mock-key", core.Task("probe", "Ping", "Ping", "probe"))
        self.assertEqual(result["summary"], "OK")
        payload = session.post.call_args.kwargs["json"]
        self.assertEqual(payload["response_format"]["type"], "json_schema")
        self.assertTrue(payload["response_format"]["json_schema"]["strict"])
        self.assertEqual(payload["model"], "openai/gpt-oss-120b")
        self.assertIn("GROQ_API_OK", core.LOG_FILE.read_text())

    def test_invalid_completion_is_not_logged_as_success(self):
        response = Mock(status_code=200)
        response.json.return_value = {"choices": [{
            "finish_reason": "length", "message": {"content": "{}"}
        }]}
        with self.assertRaises(ValueError):
            core.groq_completion(Mock(post=Mock(return_value=response)), "key",
                                 core.Task("k", "x", "y", "local"))
        self.assertNotIn("GROQ_API_OK", core.LOG_FILE.read_text())

    def test_probe_does_not_create_task_state(self):
        with patch.dict("os.environ", {"GROQ_API_KEY": "mock-key"}), patch.object(
            core, "groq_completion", return_value={
                "summary": "Connected", "files": [], "review_notes": []
            }
        ) as mocked:
            with requests.Session() as session:
                self.assertEqual(core.run_probe(session), 0)
        mocked.assert_called_once()
        self.assertFalse(core.STATE_FILE.exists())
        self.assertIn("PROBE_SUCCESS", core.LOG_FILE.read_text())

    def test_rejects_unsafe_paths(self):
        for path in ("../../agent_core.py", "/tmp/bad", ".github/workflows/bad.yml",
                     "folder\\bad.py", "", "a/../b", "a//b", "./a"):
            with self.subTest(path=path), self.assertRaises(ValueError):
                core.safe_relative_path(path)

    def test_rejects_oversized_generated_output(self):
        response = {"summary": "S", "files": [{"path": "big.txt", "content": "a" * 250001}],
                    "review_notes": []}
        with self.assertRaises(ValueError):
            core.save_result(core.local_tasks()[0], response)

    def test_github_issue_selection_and_untrusted_filter(self):
        response = Mock(status_code=200)
        response.json.return_value = [
            self.issue(3), self.issue(2, author="other-user"),
            self.issue(4, label="not-agent"),
            {**self.issue(6), "pull_request": {"url": "https://example.invalid"}},
            self.issue(1),
        ]
        session = Mock(get=Mock(return_value=response))
        tasks = core.github_tasks(session, "token", "zalfaoac-alt/Ecangi-ai-agent")
        self.assertEqual([task.key for task in tasks], [
            "issue:zalfaoac-alt/Ecangi-ai-agent#1", "issue:zalfaoac-alt/Ecangi-ai-agent#3"
        ])
        self.assertEqual(tasks[0].issue_url,
                         "https://github.com/zalfaoac-alt/Ecangi-ai-agent/issues/1")
        self.assertEqual(session.get.call_args.kwargs["params"]["labels"], "ai-agent")

    def test_custom_trusted_author_list(self):
        with patch.dict("os.environ", {"AGENT_TRUSTED_ISSUE_AUTHORS": "alice,bob"}):
            self.assertEqual(core.trusted_issue_authors("owner/repo"), {"alice", "bob"})

    def test_github_credentials_required(self):
        with requests.Session() as session:
            with self.assertRaises(ValueError):
                core.github_tasks(session, "", "owner/repo")
            with self.assertRaises(ValueError):
                core.run_tasks(session, "issues")

    def test_issue_end_to_end_deduplication(self):
        issue = core.Task("issue:owner/repo#8", "Write plan", "Project specification",
                          "github-issue", "https://github.com/owner/repo/issues/8")
        with patch.dict("os.environ", {"GROQ_API_KEY": "mock-key"}), patch.object(
            core, "github_tasks", return_value=[issue]
        ), patch.object(core, "groq_completion", return_value=self.draft("report.md")) as mocked:
            with requests.Session() as session:
                self.assertEqual(core.run_tasks(session, "issues"), 0)
                self.assertEqual(core.run_tasks(session, "issues"), 0)
        self.assertEqual(mocked.call_count, 1)
        state = json.loads(core.STATE_FILE.read_text())
        metadata = json.loads((self.root / state[issue.key]["output_dir"] / "result.json").read_text())
        self.assertEqual(metadata["task"]["issue_url"], issue.issue_url)

    def test_empty_issue_queue_requires_no_groq_secret(self):
        with patch.dict("os.environ", {"GROQ_API_KEY": ""}), patch.object(
            core, "github_tasks", return_value=[]
        ), patch.object(core, "groq_completion") as mocked:
            with requests.Session() as session:
                self.assertEqual(core.run_tasks(session, "issues"), 0)
        mocked.assert_not_called()

    def test_failed_tasks_retry_at_most_three_times(self):
        with patch.dict("os.environ", {"GROQ_API_KEY": "mock-key"}), patch.object(
            core, "groq_completion", side_effect=RuntimeError("mock outage")
        ) as mocked:
            with requests.Session() as session:
                for _ in range(4):
                    core.run_tasks(session, "local")
        self.assertEqual(mocked.call_count, 3)
        state = json.loads(core.STATE_FILE.read_text())
        self.assertEqual(state["local:abc"]["attempts"], 3)
        self.assertEqual(state["local:abc"]["status"], "error")

    def test_manual_retry_overrides_attempt_limit(self):
        task = core.local_tasks()[0]
        core.atomic_json(core.STATE_FILE, {
            task.key: {"status": "error", "digest": task.digest, "attempts": 3}
        })
        with patch.dict("os.environ", {"GROQ_API_KEY": "mock-key"}), patch.object(
            core, "groq_completion", return_value=self.draft()
        ) as mocked:
            with requests.Session() as session:
                self.assertEqual(core.run_tasks(session, "local", retry_failed=True), 0)
        mocked.assert_called_once()

    def test_invalid_local_task_file_detected(self):
        core.TASKS_FILE.write_text("{}", encoding="utf-8")
        with self.assertRaises(ValueError):
            core.local_tasks()

    def test_duplicate_local_task_ids_detected(self):
        core.TASKS_FILE.write_text(json.dumps(self.local_data * 2), encoding="utf-8")
        with self.assertRaises(ValueError):
            core.local_tasks()

    def test_missing_secret_errors_only_if_pending_tasks(self):
        with patch.dict("os.environ", {"GROQ_API_KEY": ""}):
            with requests.Session() as session:
                with self.assertRaises(ValueError):
                    core.run_tasks(session, "local")


if __name__ == "__main__":
    unittest.main()
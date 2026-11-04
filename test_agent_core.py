import io
import json
import logging
import tempfile
import unittest
from pathlib import Path
from unittest.mock import Mock, patch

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
        ):
            patcher = patch.object(core, name, value)
            patcher.start()
            self.addCleanup(patcher.stop)
        (root / "tasks.json").write_text(json.dumps([
            {"id": "abc", "title": "Draft", "description": "Produce a draft"}
        ]), encoding="utf-8")
        core.setup_logging()
        for handler in core.LOGGER.handlers:
            if type(handler) is logging.StreamHandler:
                handler.setStream(io.StringIO())
        self.root = root

    def test_local_task_load(self):
        task = core.local_tasks()[0]
        self.assertEqual(task.key, "local:abc")
        self.assertEqual(len(task.digest), 64)

    def test_end_to_end_persistence_and_deduplication(self):
        result = {"summary": "Draft", "files": [
            {"path": "code/demo.py", "content": "print('test')\n"}
        ], "review_notes": ["Review needed"]}
        with patch.dict("os.environ", {"GROQ_API_KEY": "fake"}), patch.object(
            core, "groq_completion", return_value=result
        ) as mocked:
            with __import__("requests").Session() as session:
                self.assertEqual(core.run_tasks(session, "local"), 0)
                self.assertEqual(core.run_tasks(session, "local"), 0)
        self.assertEqual(mocked.call_count, 1)
        state = json.loads((self.root / "task_state.json").read_text(encoding="utf-8"))
        output = self.root / state["local:abc"]["output_dir"]
        self.assertTrue((output / "result.json").exists())
        self.assertEqual((output / "code/demo.py").read_text(), "print('test')\n")

    def test_changed_task_is_reprocessed(self):
        result = {"summary": "Draft", "files": [], "review_notes": []}
        with patch.dict("os.environ", {"GROQ_API_KEY": "fake"}), patch.object(
            core, "groq_completion", return_value=result
        ) as mocked:
            with __import__("requests").Session() as session:
                core.run_tasks(session, "local")
                (self.root / "tasks.json").write_text(json.dumps([
                    {"id": "abc", "title": "Draft", "description": "Changed"}
                ]))
                core.run_tasks(session, "local")
        self.assertEqual(mocked.call_count, 2)

    def test_http_request_uses_strict_schema_and_logs_verified_success(self):
        response = Mock(status_code=200)
        response.json.return_value = {
            "id": "chatcmpl-verified",
            "choices": [{"finish_reason": "stop", "message": {"content": json.dumps({
                "summary": "OK", "files": [], "review_notes": []
            })}}],
        }
        session = Mock()
        session.post.return_value = response
        result = core.groq_completion(session, "fake", core.Task("probe", "Ping", "Ping", "probe"))
        self.assertEqual(result["summary"], "OK")
        payload = session.post.call_args.kwargs["json"]
        self.assertEqual(payload["response_format"]["type"], "json_schema")
        self.assertTrue(payload["response_format"]["json_schema"]["strict"])
        self.assertEqual(payload["model"], "openai/gpt-oss-120b")
        self.assertIn("GROQ_API_OK", (self.root / "execution_log.txt").read_text())

    def test_probe_logs_only_after_valid_response(self):
        result = {"summary": "Connected", "files": [], "review_notes": []}
        with patch.dict("os.environ", {"GROQ_API_KEY": "fake"}), patch.object(
            core, "groq_completion", return_value=result
        ) as mocked:
            with __import__("requests").Session() as session:
                self.assertEqual(core.run_probe(session), 0)
        self.assertEqual(mocked.call_count, 1)
        self.assertIn("PROBE_SUCCESS", (self.root / "execution_log.txt").read_text())
        self.assertFalse((self.root / "task_state.json").exists())

    def test_rejects_unsafe_paths(self):
        for path in ("../../agent_core.py", "/tmp/bad", ".github/workflows/bad.yml",
                     "folder\\bad.py", "", "a/../b", "a//b", "./a"):
            with self.subTest(path=path), self.assertRaises(ValueError):
                core.safe_relative_path(path)

    def test_rejects_incomplete_output(self):
        response = Mock(status_code=200)
        response.json.return_value = {"choices": [{
            "finish_reason": "length", "message": {"content": "{}"}
        }]}
        session = Mock(post=Mock(return_value=response))
        with self.assertRaises(ValueError):
            core.groq_completion(session, "fake", core.Task("k", "x", "y", "local"))
        self.assertNotIn("GROQ_API_OK", (self.root / "execution_log.txt").read_text())

    def test_github_issues_filter_pull_requests(self):
        response = Mock()
        response.json.return_value = [
            {"number": 1, "title": "Issue", "body": "Report"},
            {"number": 2, "title": "PR", "pull_request": {"url": "test"}},
        ]
        session = Mock(get=Mock(return_value=response))
        tasks = core.github_tasks(session, "token", "owner/repo")
        self.assertEqual(len(tasks), 1)
        self.assertEqual(tasks[0].key, "issue:owner/repo#1")

    def test_task_api_error_is_retriable(self):
        with patch.dict("os.environ", {"GROQ_API_KEY": "fake"}), patch.object(
            core, "groq_completion", side_effect=RuntimeError("HTTP_429")
        ):
            with __import__("requests").Session() as session:
                self.assertEqual(core.run_tasks(session, "local"), 1)
        state = json.loads((self.root / "task_state.json").read_text())
        self.assertEqual(state["local:abc"]["status"], "error")

    def test_missing_secret_errors_before_task_execution(self):
        with patch.dict("os.environ", {"GROQ_API_KEY": ""}):
            with __import__("requests").Session() as session:
                with self.assertRaises(ValueError):
                    core.run_tasks(session, "local")


if __name__ == "__main__":
    unittest.main()

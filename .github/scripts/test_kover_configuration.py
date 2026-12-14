"""Integration regression: exercise Gradle's real Kover 0.9.11 DSL."""
import os
import shlex
import subprocess
import tempfile
import unittest
from pathlib import Path

GUARD = Path(__file__).resolve().with_name("quality-ratchet.init.gradle")
PLUGIN = "org.jetbrains.kotlinx.kover"


class KoverConfigurationTest(unittest.TestCase):
    def test_effective_kover_restrictions(self):
        cases = {
            "unrestricted": ("", False),
            "include_filter": ("kover.reports.filters.includes.classes('example.*')", True),
            "exclude_filter": ("kover.reports.filters.excludes.classes('example.Hidden')", True),
            "report_restriction": ("kover.currentProject.sources.excludeJava.set(true)", True),
            "instrumentation_exclusion": ("kover.currentProject.instrumentation.excludedClasses.add('example.Hidden')", True),
            "indirect_script": ("apply from: 'delegated.gradle'", True),
        }
        command = shlex.split(os.getenv("RATCHET_GRADLE", "gradle"))
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            (root / "settings.gradle").write_text(
                'pluginManagement { repositories { maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2/") }; gradlePluginPortal() } }\n'
                "rootProject.name = 'fixture'\ninclude ':app'\n")
            app = root / "app"
            app.mkdir()
            (app / "delegated.gradle").write_text(
                "extensions.getByName('kover').reports.filters.excludes.classes('example.Hidden')\n")
            for name, (script, rejected) in cases.items():
                with self.subTest(case=name):
                    (app / "build.gradle").write_text(
                        "plugins { id 'java'; id '" + PLUGIN + "' version '0.9.11' }\n" + script + "\n")
                    run = subprocess.run(
                        [*command, "-I", str(GUARD), "--console=plain", "-p", str(root), ":app:help"],
                        check=False, text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                    )
                    if rejected:
                        self.assertNotEqual(0, run.returncode, run.stdout)
                        self.assertIn("Kover coverage policy changed", run.stdout)
                    else:
                        self.assertEqual(0, run.returncode, run.stdout)


if __name__ == "__main__":
    unittest.main()

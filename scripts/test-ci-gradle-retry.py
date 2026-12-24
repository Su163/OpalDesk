#!/usr/bin/env python3
"""Ensure CI retry is bounded and cannot conceal ordinary build or test failures."""

import os
from pathlib import Path
import subprocess
import tempfile
import unittest

SCRIPT = Path(__file__).resolve().with_name("ci-gradle-retry.sh")
PLUGIN_ERROR = (
    "- Plugin Repositories (could not resolve plugin artifact "
    "'org.gradle.toolchains.foojay-resolver-convention:marker:1.0.0')"
)


class GradleRetryTest(unittest.TestCase):
    def run_attempts(self, first_message, first_status, second_status=0):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            counter = root / "count"
            fake = root / "fake-gradle"
            fake.write_text(
                "#!/usr/bin/env bash\n"
                'if [[ -f "$COUNTER" ]]; then\n'
                '  echo 2 > "$COUNTER"\n'
                '  exit "$SECOND_STATUS"\n'
                'fi\n'
                'echo 1 > "$COUNTER"\n'
                'printf "%s\\n" "$FIRST_MESSAGE" >&2\n'
                'exit "$FIRST_STATUS"\n'
            )
            fake.chmod(0o755)
            sleep = root / "sleep"
            sleep.write_text("#!/bin/sh\nexit 0\n")
            sleep.chmod(0o755)
            env = dict(
                os.environ,
                COUNTER=str(counter),
                FIRST_MESSAGE=first_message,
                FIRST_STATUS=str(first_status),
                SECOND_STATUS=str(second_status),
                RUNNER_TEMP=directory,
                PATH=f"{root}:{os.environ['PATH']}",
            )
            result = subprocess.run(
                ["bash", str(SCRIPT), str(fake)],
                env=env,
                capture_output=True,
                text=True,
                check=False,
            )
            return result.returncode, int(counter.read_text())

    def test_retry_plugin_resolution_once(self):
        self.assertEqual(self.run_attempts(PLUGIN_ERROR, 1), (0, 2))

    def test_second_error_is_not_ignored(self):
        self.assertEqual(self.run_attempts(PLUGIN_ERROR, 1, 7), (7, 2))

    def test_non_plugin_failures_not_retried(self):
        for message in ("Java compilation error", "There were failing tests", "Invalid signing key"):
            with self.subTest(message=message):
                self.assertEqual(self.run_attempts(message, 3), (3, 1))

    def test_success_not_retried(self):
        self.assertEqual(self.run_attempts("BUILD SUCCESSFUL", 0), (0, 1))


if __name__ == "__main__":
    unittest.main()

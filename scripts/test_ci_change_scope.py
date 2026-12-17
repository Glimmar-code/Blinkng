#!/usr/bin/env python3
"""Regression tests for change-aware BLINK CI suite selection."""
from __future__ import annotations
import importlib.util
from pathlib import Path
import unittest

SPEC = importlib.util.spec_from_file_location(
    "ci_change_scope", Path(__file__).with_name("ci_change_scope.py"))
scope = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(scope)


class ChangeScopeTests(unittest.TestCase):
    def test_documentation_only_skips_all_platform_suites(self):
        self.assertEqual(scope.classify(["README.md", "docs/notes.md"]),
                         {"android": False, "windows": False,
                          "backend": False, "parity": False})

    def test_android_feature_runs_android_and_parity_only(self):
        result = scope.classify(["app/src/main/java/com/example/Screen.kt"])
        self.assertEqual(result, {"android": True, "windows": False,
                                  "backend": False, "parity": True})

    def test_windows_feature_runs_windows_and_parity_only(self):
        result = scope.classify(["desktopApp/src/main/kotlin/Screen.kt"])
        self.assertEqual(result, {"android": False, "windows": True,
                                  "backend": False, "parity": True})

    def test_backend_migration_runs_backend_only(self):
        result = scope.classify(["supabase/migrations/20261214_feature.sql"])
        self.assertEqual(result, {"android": False, "windows": False,
                                  "backend": True, "parity": False})

    def test_shared_code_runs_both_platforms_and_parity(self):
        result = scope.classify(["shared/src/Common.kt"])
        self.assertEqual(result, {"android": True, "windows": True,
                                  "backend": False, "parity": True})

    def test_unknown_event_fails_open(self):
        self.assertTrue(all(scope.classify(None).values()))

    def test_classifier_change_fails_open(self):
        self.assertTrue(all(scope.classify(["scripts/ci_change_scope.py"]).values()))


if __name__ == "__main__":
    unittest.main()

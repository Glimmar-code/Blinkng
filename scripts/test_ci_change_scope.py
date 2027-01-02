#!/usr/bin/env python3
"""Regression tests for Android/backend change-aware CI selection."""
from __future__ import annotations
import importlib.util
from pathlib import Path
import unittest

SPEC = importlib.util.spec_from_file_location(
    "ci_change_scope", Path(__file__).with_name("ci_change_scope.py"))
scope = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(scope)


class ChangeScopeTests(unittest.TestCase):
    def test_documentation_only_skips_platform_suites(self):
        self.assertEqual(scope.classify(["README.md", "docs/notes.md"]),
                         {"android": False, "backend": False})

    def test_android_feature_runs_android_only(self):
        result = scope.classify(["app/src/main/java/com/example/Screen.kt"])
        self.assertEqual(result, {"android": True, "backend": False})

    def test_backend_migration_runs_backend_only(self):
        result = scope.classify(["supabase/migrations/20261214_feature.sql"])
        self.assertEqual(result, {"android": False, "backend": True})

    def test_shared_code_runs_android_validation(self):
        result = scope.classify(["shared/src/Common.kt"])
        self.assertEqual(result, {"android": True, "backend": False})

    def test_android_ci_policy_changes_run_android_validation(self):
        result = scope.classify(["scripts/ci_change_scope.py"])
        self.assertEqual(result, {"android": True, "backend": True})

    def test_unknown_event_fails_open(self):
        self.assertTrue(all(scope.classify(None).values()))


if __name__ == "__main__":
    unittest.main()

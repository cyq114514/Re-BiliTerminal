"""Shared rotary input can affect native player behavior; PRs must run Indexed QA."""
import re
import unittest
from pathlib import Path

WORKFLOW = Path(__file__).resolve().parents[2] / ".github/workflows/indexed-dash-compat.yml"
ROTARY = "app/src/main/java/com/RobinNotBad/BiliClient/util/RotaryScrollHelper.java"

def has_exact_rotary_pr_path(workflow):
    # This contract intentionally checks the exact pull_request path list, not
    # a workflow_dispatch trigger or another job's unrelated source reference.
    match = re.search(r"(?m)^  pull_request:\n((?:    [^\n]*\n|      [^\n]*\n)+)", workflow)
    if match is None:
        return False
    paths = re.findall(r"(?m)^      - '([^']+)'$", match.group(1))
    return "    paths:\n" in match.group(1) and paths.count(ROTARY) == 1

class RotaryIndexedTriggerTest(unittest.TestCase):
    def test_shared_rotary_source_triggers_existing_native_pr_matrix(self):
        workflow = WORKFLOW.read_text()
        self.assertTrue(has_exact_rotary_pr_path(workflow))
        line = "      - '" + ROTARY + "'\n"
        self.assertFalse(has_exact_rotary_pr_path(workflow.replace(line, "")))
        self.assertFalse(has_exact_rotary_pr_path(workflow.replace(line, line + line)))
        self.assertFalse(has_exact_rotary_pr_path(workflow.replace(line, "") + "\n# " + ROTARY + "\n"))

"""Summarize AGP debug lint reports without attesting lintDebug."""
import os
from collections import Counter
from pathlib import Path
from xml.etree import ElementTree


def summarize(directory):
    xml = (directory / "lint-results-debug.xml").read_bytes()
    if not (directory / "lint-results-debug.html").stat().st_size:
        raise ValueError("empty lint HTML report")
    root = ElementTree.fromstring(xml)
    if root.tag != "issues" or not root.get("format"):
        raise ValueError("unexpected lint XML")
    counts = Counter()
    for item in root:
        severity = item.get("severity")
        if item.tag != "issue" or not item.get("id") or severity not in (
                "Fatal", "Error", "Warning", "Information", "Ignore"):
            raise ValueError("unexpected lint issue")
        counts[severity] += 1
    errors = counts["Error"] + counts["Fatal"]
    state = "FINDINGS" if counts else "NO_FINDINGS"
    return (f"Debug lint (report only) — {state} | errors incl. fatal: {errors} | "
            f"warnings: {counts['Warning']} | other: {sum(counts.values()) - errors - counts['Warning']}")


if __name__ == "__main__":
    message = summarize(Path("app/build/reports"))
    print(("::warning::" if "— FINDINGS" in message else "") + message)
    if os.getenv("GITHUB_STEP_SUMMARY"):
        with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as summary:
            print("### " + message, file=summary)
            print("Strict lintDebug not run in this job. See android-lint-debug.", file=summary)

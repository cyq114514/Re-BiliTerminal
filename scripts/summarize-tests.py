#!/usr/bin/env python3
"""Summarize real Gradle JUnit XML (see junit-evidence.md for CLI and exit contract)."""
import argparse
import os
from collections import Counter, defaultdict
from pathlib import Path

from junit_evidence import EvidenceError, add_contract_options, check_contract, read_reports

DEFAULT_DIR = "app/build/test-results/testDebugUnitTest"


def gh_escape(text):
    return text.replace("%", "%25").replace("\r", "%0D").replace("\n", "%0A")


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("results_dir", nargs="?", type=Path, default=Path(DEFAULT_DIR))
    add_contract_options(ap)
    args = ap.parse_args()
    cases, elapsed = {}, 0.0
    problem = ""
    parsed = False
    try:
        cases, elapsed = read_reports(list(args.results_dir.glob("TEST-*.xml")))
        parsed = True
        check_contract(cases, args)
    except EvidenceError as exc:
        problem = str(exc)
    counts = Counter(c.status for c in cases.values())
    bad = counts["FAIL"] + counts["ERROR"]
    status = "NOT RUN / INCOMPLETE" if problem else ("FAIL" if bad else "PASS")
    lines = [f"## JVM 单元测试：{status}", ""]
    if parsed:
        lines.extend([f"- 用例总数：**{len(cases)}**",
                      f"- 失败：**{counts['FAIL']}** ｜ 错误：**{counts['ERROR']}** ｜ 跳过：**{counts['SKIP']}**",
                      f"- 耗时：**{elapsed:.1f}s**"])
    else:
        lines.append("- 用例总数、失败、错误、跳过与耗时：未知（没有完整的有效 XML）")
    lines.append(f"- 结果目录：`{args.results_dir}`")
    if problem:
        lines.append("- 证据缺失或无效：" + problem)
        print(f"::error title=测试证据无效::{gh_escape(problem)}")
    per_class = defaultdict(list)
    for row in cases.values():
        per_class[row.classname].append(row)
    lines.extend(["", "| 测试类 | 用例 | 失败 | 错误 | 跳过 |", "|---|---:|---:|---:|---:|"])
    for name, rows in sorted(per_class.items()):
        c = Counter(r.status for r in rows)
        lines.append(f"| `{name}` | {len(rows)} | {c['FAIL']} | {c['ERROR']} | {c['SKIP']} |")
    for row in sorted(cases.values(), key=lambda r: r.id):
        if row.status in {"FAIL", "ERROR"}:
            message = f"{row.id} — {row.message}"
            lines.append(f"- **{row.status}** {message}")
            print(f"::error title=测试失败::{gh_escape(message)}")
        elif row.status == "SKIP":
            lines.append(f"- **SKIP** `{row.id}`")
    text = "\n".join(lines)
    print(text)
    if os.environ.get("GITHUB_STEP_SUMMARY"):
        with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as out:
            out.write(text + "\n")
    # Without --required/--contract Gradle owns failures; never claim PASS for incomplete evidence.
    if problem:
        return 2
    return int(bool(bad and (args.required or args.expect_method or args.contract is not None)))


if __name__ == "__main__":
    raise SystemExit(main())

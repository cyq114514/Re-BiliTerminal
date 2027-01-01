#!/usr/bin/env python3
"""把 UI 冒烟产物汇总为 status.json / index.html / job-summary.md。"""
import argparse
import html
import json
import os
import sys
from collections import Counter
from datetime import datetime, timezone
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from junit_evidence import EvidenceError, add_contract_options, check_contract, read_reports
from ci_emulator.preflight import ABI_VALUES, failure_receipt, standard_abi_matches, workflow_lane


def esc(s):
    return html.escape("" if s is None else str(s))


def preflight_abi_binding(env):
    """Bind preflight diagnostics to the configured lane, never receipt data."""
    expected = env.get("CI_EXPECTED_ABI") or None
    lane = workflow_lane(env)
    if lane == "standard":
        return standard_abi_matches(env, expected), expected
    # The existing Watch acceptance is deliberately still an unwired lane:
    # only its old null ABI receipt is admissible until that lane is migrated.
    if lane == "watch":
        return expected is None, expected
    # Cache uses its separate report reader; ambiguous hosted workflow/job is
    # not evidence. Local report callers retain their explicit/null binding.
    if env.get("GITHUB_ACTIONS") == "true":
        return False, expected
    if expected is None:
        return True, None
    arch = env.get("UI_ARCH")
    return expected in ABI_VALUES and (not arch or arch == expected), expected


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--report-dir", required=True)
    ap.add_argument("--device-id", required=True)
    ap.add_argument("--label", default="")
    ap.add_argument("--api", default="")
    ap.add_argument("--run-url", default="")
    ap.add_argument("--commit", default="")
    ap.add_argument("--instrumentation-exit", type=int, default=0)
    ap.add_argument("--hiwear-ime-host-exit", type=int, default=0)
    ap.add_argument("--expect-class", action="append", default=[])
    ap.add_argument("--cold-start-failed", action="store_true")
    add_contract_options(ap)
    args = ap.parse_args()
    rd = Path(args.report_dir)

    device = {}
    if (rd / "device-info.json").is_file():
        device = json.loads((rd / "device-info.json").read_text(encoding="utf-8"))
    frames = {}
    if (rd / "diff" / "summary.json").is_file():
        frames = json.loads((rd / "diff" / "summary.json").read_text(encoding="utf-8"))

    cases, suite_time = {}, 0.0
    parsed = False
    infra_reason = ""
    try:
        cases, suite_time = read_reports([rd / "TEST-ui-smoke.xml"])
        parsed = True
        check_contract(cases, args, args.expect_class)
    except EvidenceError as exc:
        infra_reason = str(exc)

    counts = Counter(row.status for row in cases.values())
    total, failures, errors, skipped = len(cases), counts["FAIL"], counts["ERROR"], counts["SKIP"]
    tests = [{"classname": row.classname, "name": row.name, "time": row.time,
              "status": "FAIL" if row.status == "ERROR" else row.status,
              "message": row.message} for row in sorted(cases.values(), key=lambda r: r.id)]
    if args.cold_start_failed:
        result = "FAIL"
        infra_reason = "启动入口失败，见 cold-start.txt" + ("; " + infra_reason if infra_reason else "")
    elif failures or errors:
        result = "FAIL"
    elif infra_reason or args.instrumentation_exit or args.hiwear_ime_host_exit:
        result = "INFRA_FAILED"
        if args.instrumentation_exit:
            infra_reason += ("; " if infra_reason else "") + f"仪器化退出码 {args.instrumentation_exit}"
    else:
        result = "PASS"
    if args.hiwear_ime_host_exit:
        infra_reason += ("; " if infra_reason else "") + f"HiWear IME 宿主退出码 {args.hiwear_ime_host_exit}"

    # "INFRA_FAILED" is a historical reporter status for incomplete evidence,
    # not a proven root cause. Keep it for consumers and attach an independent
    # bounded classification; no report can authorize an automatic test retry.
    classification = "COMPLETE" if result == "PASS" else (
        "DEVICE_ASSERTION_OR_TEST_ERROR" if failures or errors or args.cold_start_failed
        else "DEVICE_OR_EVIDENCE_UNVERIFIED")
    execution = "EXECUTED" if result == "PASS" else "UNVERIFIED"
    # Standard's job-level expected serial survives the emulator step. Other
    # valid hosted callers may provide the pinned ANDROID_SERIAL.
    pins = {os.environ[k] for k in ("CI_EXPECTED_SERIAL", "ANDROID_SERIAL") if os.environ.get(k)}
    # An authentic pre-APK failure leaves only its receipt and the optional
    # fallback explanation. Even an empty/malformed JUnit, stages file, or
    # screenshot directory means the execution is contradictory, not NOT_RUN.
    # Fail closed on all other files (including a stale previous report).
    expected_file = (f"emulator-preflight-{next(iter(pins))}-attempt1.json"
                     if len(pins) == 1 else None)
    try:
        preflight_only = (expected_file is not None and
                          {p.name for p in rd.iterdir()} <= {expected_file, "infra-failure.txt"})
    except OSError:
        preflight_only = False
    abi_bound, expected_abi = preflight_abi_binding(os.environ)
    if (result != "PASS" and not parsed and not args.cold_start_failed
            and not args.hiwear_ime_host_exit and preflight_only and len(pins) == 1 and abi_bound):
        proof = failure_receipt(rd, sha=args.commit, api=args.api, serial=next(iter(pins)),
                                run=os.environ.get("GITHUB_RUN_ID"),
                                run_attempt=os.environ.get("GITHUB_RUN_ATTEMPT"), expected_abi=expected_abi)
        if proof is not None:
            classification, execution = proof["classification"], proof["device_checks"]
    screenshots = sorted(p.name for p in (rd / "screenshots").glob("*.png")) if (rd / "screenshots").is_dir() else []
    diff_pages = frames.get("pages", []) if frames else []
    diff_missing = [p["page"] for p in diff_pages if p.get("status") == "BASELINE_MISSING"]
    diff_changed = [p["page"] for p in diff_pages if p.get("status") == "OK" and (p.get("diff_ratio") or 0) > 0]

    status = {
        # Keep existing numeric fields for older consumers; they are not measurement
        # results if counts_known is false. Human-facing reports say unknown in that case.
        "counts_known": parsed,
        "evidence_valid": parsed and not infra_reason and not args.instrumentation_exit and not args.hiwear_ime_host_exit,
        "device_id": args.device_id,
        "label": args.label,
        "api": args.api,
        "result": result,
        "infra_reason": infra_reason,
        "failure_classification": classification,
        "device_execution": execution,
        "automatic_test_retry": False,
        "tests": total,
        "failures": failures,
        "errors": errors,
        "skipped": skipped,
        "duration_seconds": suite_time,
        "executed": total - skipped,
        "skipped_methods": sorted(row.id for row in cases.values() if row.status == "SKIP"),
        "strict_skip_contract": args.required or args.contract is not None,
        "instrumentation_exit": args.instrumentation_exit,
        "hiwear_ime_host_exit": args.hiwear_ime_host_exit,
        "device": device,
        "screenshots": screenshots,
        "diff": {"baseline_available": (frames or {}).get("baseline_available", False),
                 "changed_pages": diff_changed, "baseline_missing": diff_missing},
        "run_url": args.run_url,
        "commit": args.commit,
        "generated_at": datetime.now(timezone.utc).isoformat(),
    }
    (rd / "status.json").write_text(json.dumps(status, ensure_ascii=False, indent=2), encoding="utf-8")

    img_cards = "".join(
        f'<figure><img src="screenshots/{esc(n)}" alt="{esc(n)}"><figcaption>{esc(n)}</figcaption></figure>'
        for n in screenshots
    )
    diff_html = ""
    if frames:
        if not frames.get("baseline_available"):
            diff_html = '<p class="muted">尚无截图基线；本次截图可作为首批基线候选。</p>'
        else:
            rows = "".join(
                f'<tr><td>{esc(p.get("page"))}</td><td>{esc(p.get("status"))}</td>'
                f'<td>{esc(p.get("diff_ratio"))}</td></tr>' for p in diff_pages)
            diff_html = ('<table><tr><th>页面</th><th>状态</th><th>差异比例</th></tr>'
                         + rows + '</table>')
    test_rows = "".join(
        f'<tr class="{"bad" if t["status"]=="FAIL" else ""}"><td>{esc(t["classname"])}</td>'
        f'<td>{esc(t["name"])}</td><td>{esc(t["status"])}</td><td>{esc(t["time"])}</td>'
        f'<td>{esc(t["message"])}</td></tr>' for t in tests)
    stats = (f"tests={total} failures={failures} errors={errors} skipped={skipped} · {suite_time:.1f}s"
             if parsed else "counts/time unknown: incomplete XML")
    md_stats = (f"用例 {total}，失败 {failures}，错误 {errors}，跳过 {skipped}" if parsed
                else "用例数、失败、错误、跳过及耗时未知（证据不完整）")
    doc = f"""<!doctype html><html lang="zh"><meta charset="utf-8">
<title>UI 冒烟 · {esc(args.device_id)} · {esc(result)}</title>
<style>
body{{font:14px/1.5 system-ui,sans-serif;margin:24px;background:#111;color:#eee}}
h1,h2{{font-weight:600}} .bad{{color:#ff6b6b}} .ok{{color:#7bd88f}} .muted{{color:#aaa}}
table{{border-collapse:collapse;width:100%;margin:12px 0}} td,th{{border:1px solid #333;padding:6px;text-align:left}}
figure{{display:inline-block;margin:6px;width:220px;vertical-align:top}} img{{max-width:100%;border:1px solid #333}}
code{{background:#222;padding:2px 4px}}
</style>
<h1>UI 冒烟 · {esc(args.label)} ({esc(args.device_id)})</h1>
<p class="{'ok' if result=='PASS' else 'bad'}"><b>{esc(result)}</b> · {stats}</p>
{f"<p>{esc(infra_reason)}</p>" if infra_reason else ""}
<p>API {esc(args.api)} · model {esc(device.get('model'))} · sdk {esc(device.get('sdk'))} · {esc(device.get('wm_size'))} / {esc(device.get('wm_density'))} · commit <code>{esc(args.commit[:7])}</code> · <a href="{esc(args.run_url)}">run</a></p>
<h2>用例</h2><table><tr><th>class</th><th>case</th><th>status</th><th>time</th><th>message</th></tr>{test_rows}</table>
<h2>截图（{len(screenshots)}）</h2>{img_cards}
<h2>视觉差异</h2>{diff_html}
<p class="muted">原始产物：<a href="instrumentation.txt">instrumentation.txt</a> · <a href="logcat/all-threadtime.txt">logcat</a> · <a href="TEST-ui-smoke.xml">JUnit XML</a></p>
</html>"""
    (rd / "index.html").write_text(doc, encoding="utf-8")

    md = [f"## UI 冒烟 · {args.label} ({args.device_id})",
          "",
          f"- 结果：**{result}**；{md_stats}",
          f"- 设备：API {args.api}，model {device.get('model','?')}，{device.get('wm_size','?')} @ {device.get('wm_density','?')}",
          f"- 截图：{len(screenshots)} 张；视觉差异：{len(diff_changed)} 页有像素变化，{len(diff_missing)} 页缺基线",
          f"- run：{args.run_url}"]
    if infra_reason:
        md.append(f"- 运行异常：{infra_reason}")
    if result == "FAIL":
        md.append("")
        md.append("失败用例：")
        for t in tests:
            if t["status"] == "FAIL":
                md.append(f"- `{t['classname']}#{t['name']}`：{t['message']}")
    md += ["", f"- 故障阶段分类：**{classification}**；设备执行：**{execution}**；不自动重跑。"]
    (rd / "job-summary.md").write_text("\n".join(md) + "\n", encoding="utf-8")
    print(f"report: {result} {stats} screenshots={len(screenshots)}")
    if infra_reason:
        print(infra_reason)
    return 0 if result == "PASS" else (2 if result == "INFRA_FAILED" else 1)


if __name__ == "__main__":
    sys.exit(main())

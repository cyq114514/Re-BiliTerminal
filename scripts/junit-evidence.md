# JUnit evidence: JVM and Android UI

`scripts/summarize-tests.py DIR` reads all `DIR/TEST-*.xml`; `scripts/ui/make-report.py --report-dir DIR --device-id ID` reads `DIR/TEST-ui-smoke.xml`. They support the repository's Gradle and on-device UiReportListener JUnit XML: one suite, a suite wrapper, or multiple nested suites. Counts are derived from concrete, uniquely identified `classname#name` entries and checked against declared aggregates. They reject missing, malformed, truncated, duplicate, all-empty and all-skipped evidence. A report cannot detect a wholly absent class or method without a contract naming it.

**Testcase status:** Gradle and UiReportListener normally omit the optional `status` attribute: no outcome node means passed; `<failure/>`, `<error/>` or `<skipped/>` describes the respective non-pass result. When `status` is supplied its declared verdict must match that structure. Accepted spellings (case-insensitive, trimmed) are `pass/passed/success`, `fail/failed/failure`, `error`, and `skip/skipped/ignored/disabled/notrun/notexecuted`. A bare `failed` or `notexecuted` is not an execution; a conflicting, blank, or unfamiliar status (including ambiguous `run`) invalidates the evidence. A valid skip still needs the required lane’s exact allowance.

## Optional lane contract

Pass `--contract PATH` to either command. The manifest is for **one selected device/lane**; choose its path from trusted CI configuration, not a file provided by a test run. For example:

```json
{
  "version": 1,
  "required_methods": ["watch.Controls#tapReplyOpensEditor"],
  "allowed_skips": {"watch.Controls#rotatePhone": "Wear has no phone orientation change; verified in the phone lane."}
}
```

Use actual emitted IDs (including parameterized suffixes); there are no globs. A required method must exist and execute. Each skipped method needs its own reason; an allowed skip need not occur, but cannot satisfy a required method/class or a completely empty lane. An omitted optional case provides no evidence and should not be claimed as covered. Set `--required` without a manifest to reject all skips. Repeat `--expect-method CLASS#METHOD` for targeted required IDs if other methods' ordinary device-specific skips are not being gated. UI's original `--expect-class CLASS` still requires at least one executed case of each class.

Exit codes: **2** for incomplete/untrustworthy evidence, **1** for test failures in UI or JVM invocations with `--required`, `--expect-method`, or `--contract`, **0** for a passing report. JVM's legacy report-only invocation still prints **FAIL** but returns **0** on recorded test failures: Gradle owns the test exit status. Do not use the legacy report-only process exit as an independent merge gate. In absence of `--required` or `--contract`, compatible reports may include explicit device skips: inspect the counts and IDs, not just the headline. Report parsers do not certify physical hardware, authenticated services, or registration of every test not named in a contract.

Run the network-free tests: `python3 -B -m unittest discover -s scripts/ui -p 'test_*.py'`.

UI JSON retains numeric fields for older readers. If `counts_known:false`, those counters are not measurements and must not be reported as zero. A valid parse with all methods skipped has known counts but `evidence_valid:false`. Failed test assertions can be genuine execution evidence; use `result` (not just evidence validity) for pass/fail.

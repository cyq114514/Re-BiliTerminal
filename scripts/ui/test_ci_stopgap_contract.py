"""Offline regression contract for the #355 minimal security stopgap.

These checks are deliberately narrow: they verify the retained legacy workflow
structure and catch known silent regressions with mutation tests. YAML ``if``
guards are defense-in-depth only; real isolation still requires protected
Environments, Rulesets and secret migration.
"""
from pathlib import Path
import re
import unittest

import yaml

ROOT = Path(__file__).resolve().parents[2]
CI = ROOT / ".github" / "workflows" / "ci.yml"
REPO = "cyq114514/Re-BiliTerminal"
SECRET_RE = re.compile(r"secrets(?:\.|\[)|github\.token|GH_TOKEN")
ORDINARY_JOBS = {"checks", "build", "unit-test", "ui-prepare", "ui-smoke", "cache-pilot"}
EXPECTED_JOBS = ORDINARY_JOBS | {"release", "deploy-site", "pages-deploy"}
SIGNING_SECRETS = (
    "KEYSTORE_B64", "KEY_PASSWORD", "ALIAS_NAME", "ALIAS_PASSWORD",
    "BGM_PROXY_AUTH", "BGM_RB_SECRET", "DANDAN_APP_ID", "DANDAN_APP_SECRET",
)


def load():
    return yaml.load(CI.read_text(encoding="utf-8"), Loader=yaml.BaseLoader)


def normalized(value):
    return " ".join(str(value).split())


def walk(value, path=()):
    if isinstance(value, dict):
        for key, item in value.items():
            yield path + (str(key),), str(key), item
            yield from walk(item, path + (str(key),))
    elif isinstance(value, list):
        for index, item in enumerate(value):
            yield path + (str(index),), str(index), item
            yield from walk(item, path + (str(index),))


def steps(spec, job):
    return [s for s in spec["jobs"][job].get("steps", []) if isinstance(s, dict)]


def run_text(spec, job):
    return "\n".join(str(s.get("run", "")) for s in steps(spec, job))


def check_ci(spec):
    problems = []
    jobs = spec.get("jobs") if isinstance(spec.get("jobs"), dict) else {}
    if set(jobs) != EXPECTED_JOBS:
        problems.append("unexpected job set")
    if "test-apk" in str(spec):
        problems.append("signed test-apk job/artifact must stay removed")
    if spec.get("permissions") != {"contents": "read"}:
        problems.append("workflow permissions changed")
    inputs = spec.get("on", {}).get("workflow_dispatch", {}).get("inputs", {})
    if not {"ui_devices", "deploy_netlify", "deploy_pages"} <= set(inputs):
        problems.append("workflow_dispatch inputs changed")
    if "deploy_netlify" not in str(spec.get("on", {})):
        problems.append("manual netlify refresh input lost")
    for path, key, value in walk(spec):
        if key == "permissions":
            text = str(value)
            if text == "write-all" or "write-all" in text:
                problems.append("write-all permissions forbidden")
        if key == "continue-on-error":
            problems.append("continue-on-error forbidden")
        if isinstance(value, str) and SECRET_RE.search(value):
            if len(path) < 2 or path[0] != "jobs" or path[1] not in {"release", "deploy-site", "pages-deploy"}:
                problems.append("secret/token outside privileged job: " + "/".join(path))
    for job in ORDINARY_JOBS:
        if SECRET_RE.search(str(jobs.get(job))):
            problems.append("ordinary job references secrets/token: " + job)
        if isinstance(jobs.get(job, {}).get("permissions"), dict):
            perms = jobs[job]["permissions"]
            if any("write" in str(v) for v in perms.values()):
                problems.append("ordinary job write permission: " + job)
    # Release must only be reachable from a trusted repository tag-creation push.
    release = jobs.get("release", {})
    rel_if = normalized(release.get("if", ""))
    for token in (
        "github.repository == '" + REPO + "'",
        "github.event_name == 'push'",
        "github.ref_type == 'tag'",
        "startsWith(github.ref, 'refs/tags/v')",
        "github.event.created == true",
        "github.event.forced == false",
        "github.event.deleted == false",
    ):
        if token not in rel_if:
            problems.append("release condition missing: " + token)
    if "always()" in rel_if:
        problems.append("release condition must not use always()")
    if release.get("needs") != ["build", "checks", "unit-test"]:
        problems.append("release needs changed")
    if release.get("permissions") != {"contents": "write"}:
        problems.append("release permissions changed")
    rel_runs = run_text(spec, "release")
    for needle in (
        "./gradlew :app:assembleRelease",
        "scripts/check-release.sh",
        "apksigner", "verify --print-certs",
        "dump badging",
        "mipmap/tutorial_",
        "gh release upload",
        "update.json",
    ):
        if needle not in rel_runs:
            problems.append("release verification missing: " + needle)
    if "按同 tag 补发处理" in rel_runs or "::error::已存在" not in rel_runs:
        problems.append("silent same-tag reissue must be rejected")
    if "exit 1" not in rel_runs:
        problems.append("existing release rejection missing")
    release_steps = steps(spec, "release")
    uploads = [s for s in release_steps if str(s.get("uses", "")).startswith("actions/upload-artifact@")]
    if uploads:
        problems.append("raw signed release APK artifact upload must stay removed")
    if "Re-BiliTerminal-release" in str(spec):
        problems.append("release artifact name must stay removed")
    java_steps = [s for s in release_steps if str(s.get("uses", "")).startswith("actions/setup-java@")]
    if len(java_steps) != 1 or "cache" in (java_steps[0].get("with") if isinstance(java_steps[0].get("with"), dict) else {}):
        problems.append("release job Gradle cache must be disabled")
    cleanup = [s for s in release_steps if "清理临时凭据" in str(s.get("name", ""))]
    if len(cleanup) != 1 or "always()" not in str(cleanup[0].get("if", "")):
        problems.append("release cleanup step missing or not always()")
    else:
        text = str(cleanup[0].get("run", ""))
        if "rm -f -- local.properties" not in text or "$HOME/release.jks" not in text:
            problems.append("release cleanup incomplete")
    # Deployment jobs: existing cadence and scripts preserved, manual only on main.
    netlify = jobs.get("deploy-site", {})
    netlify_if = normalized(netlify.get("if", ""))
    for token in (
        "github.repository == '" + REPO + "'",
        "always()",
        "github.event_name == 'push'",
        "github.ref_type == 'tag'",
        "github.event.created == true",
        "github.event.forced == false",
        "github.event.deleted == false",
        "needs.release.result == 'success'",
        "github.event_name == 'workflow_dispatch'",
        "github.ref == 'refs/heads/main'",
        "inputs.deploy_netlify == true",
    ):
        if token not in netlify_if:
            problems.append("deploy-netlify condition missing: " + token)
    if netlify.get("needs") != ["release"]:
        problems.append("deploy-netlify needs changed")
    netlify_runs = run_text(spec, "deploy-site")
    for needle in ("scripts/site/should-deploy.sh", "scripts/site/assemble.sh", "netlify deploy"):
        if needle not in netlify_runs:
            problems.append("netlify cadence/deploy missing: " + needle)
    pages = jobs.get("pages-deploy", {})
    pages_if = normalized(pages.get("if", ""))
    for token in (
        "github.repository == '" + REPO + "'",
        "always()",
        "github.event_name == 'push'",
        "github.ref_type == 'tag'",
        "github.event.created == true",
        "github.event.forced == false",
        "github.event.deleted == false",
        "needs.release.result == 'success'",
        "github.event_name == 'workflow_dispatch'",
        "github.ref == 'refs/heads/main'",
        "inputs.deploy_pages == true",
    ):
        if token not in pages_if:
            problems.append("pages condition missing: " + token)
    if pages.get("permissions") != {"contents": "read", "pages": "write", "id-token": "write"}:
        problems.append("pages permissions changed")
    pages_runs = run_text(spec, "pages-deploy")
    pages_uses = [str(s.get("uses", "")) for s in steps(spec, "pages-deploy")]
    for needle in ("gh release download", "update.json", "scripts/site/assemble.sh pages"):
        if needle not in pages_runs:
            problems.append("pages deploy missing: " + needle)
    for action in ("actions/upload-pages-artifact@", "actions/deploy-pages@"):
        if not any(item.startswith(action) for item in pages_uses):
            problems.append("pages deploy action missing: " + action)
    for job in ("release", "deploy-site", "pages-deploy"):
        for line in run_text(spec, job).splitlines():
            if "|| true" in line or "continue-on-error" in line:
                if any(gate in line for gate in (
                        "check-release.sh", "apksigner", "scripts/site/should-deploy.sh",
                        "scripts/site/assemble.sh", "netlify deploy")):
                    problems.append("gate command masked with || true in " + job)
    # Checkout persistence check via step objects.
    for job_name, job in jobs.items():
        for step in job.get("steps", []):
            if isinstance(step, dict) and str(step.get("uses", "")).startswith("actions/checkout@"):
                w = step.get("with") if isinstance(step.get("with"), dict) else {}
                if str(w.get("persist-credentials", "")).lower() != "false":
                    problems.append("checkout persists credentials in " + job_name)
    return sorted(set(problems))


class StopgapContractTests(unittest.TestCase):
    def test_current_ci_passes(self):
        self.assertEqual([], check_ci(load()))

    def test_negative_review_mutations_are_rejected(self):
        mutations = {}
        mutations["reintroduce test-apk"] = lambda s: s["jobs"].__setitem__(
            "test-apk", {"runs-on": "ubuntu-latest", "steps": [{"run": "echo hi"}]})
        mutations["bracket secret in checks"] = lambda s: s["jobs"]["checks"]["steps"][0].__setitem__(
            "env", {"X": "${{ secrets['KEYSTORE_B64'] }}"})
        mutations["token in ordinary job"] = lambda s: s["jobs"]["checks"]["steps"][0].__setitem__(
            "env", {"GH_TOKEN": "${{ github.token }}"})
        mutations["write-all"] = lambda s: s.__setitem__("permissions", "write-all")
        mutations["expression continue-on-error"] = lambda s: s["jobs"]["unit-test"]["steps"][0].__setitem__(
            "continue-on-error", "${{ github.event_name == 'push' }}")
        mutations["echo replaces check-release"] = lambda s: next(
            x for x in s["jobs"]["release"]["steps"] if "scripts/check-release.sh" in str(x.get("run", ""))
        ).__setitem__("run", "echo passed")
        mutations["echo replaces apksigner"] = lambda s: next(
            x for x in s["jobs"]["release"]["steps"] if "apksigner" in str(x.get("run", ""))
        ).__setitem__("run", "echo signed")
        mutations["manual tag dispatch allowed"] = lambda s: s["jobs"]["release"].__setitem__(
            "if", normalized(s["jobs"]["release"]["if"]).replace("github.event_name == 'push'", "github.event_name != 'schedule'"))
        mutations["forced update allowed"] = lambda s: s["jobs"]["release"].__setitem__(
            "if", normalized(s["jobs"]["release"]["if"]).replace("github.event.forced == false ", ""))
        mutations["always on release"] = lambda s: s["jobs"]["release"].__setitem__(
            "if", "always() && " + normalized(s["jobs"]["release"]["if"]))
        mutations["skip existing release check"] = lambda s: next(
            x for x in s["jobs"]["release"]["steps"] if "已存在" in str(x.get("run", ""))
        ).__setitem__("run", "echo ok")
        mutations["re-add raw release artifact upload"] = lambda s: s["jobs"]["release"]["steps"].append({
            "name": "bad upload", "uses": "actions/upload-artifact@v4",
            "with": {"path": "app/build/outputs/apk/release/*.apk", "retention-days": "1"},
        })
        mutations["enable release Gradle cache"] = lambda s: next(
            x for x in s["jobs"]["release"]["steps"]
            if str(x.get("uses", "")).startswith("actions/setup-java@")
        )["with"].__setitem__("cache", "gradle")
        mutations["remove cleanup always"] = lambda s: next(
            x for x in s["jobs"]["release"]["steps"] if "清理临时凭据" in str(x.get("name", ""))
        ).pop("if")
        def mask_gate(s):
            step = next(x for x in s["jobs"]["deploy-site"]["steps"]
                        if "should-deploy.sh" in str(x.get("run", "")))
            step["run"] = str(step["run"]).replace("./scripts/site/should-deploy.sh",
                                                    "./scripts/site/should-deploy.sh || true")
        mutations["deploy masked || true"] = mask_gate
        mutations["manual deploy not main"] = lambda s: s["jobs"]["deploy-site"].__setitem__(
            "if", normalized(s["jobs"]["deploy-site"]["if"]).replace("github.ref == 'refs/heads/main' && ", ""))
        mutations["deploy always bypass success"] = lambda s: s["jobs"]["deploy-site"].__setitem__(
            "if", normalized(s["jobs"]["deploy-site"]["if"]).replace("needs.release.result == 'success'", "true"))
        mutations["wrong checkout persistence"] = lambda s: next(
            x for x in s["jobs"]["release"]["steps"] if str(x.get("uses", "")).startswith("actions/checkout@")
        )["with"].pop("persist-credentials")
        mutations["remove netlify needs"] = lambda s: s["jobs"]["deploy-site"].pop("needs")
        mutations["manual pages input wrong"] = lambda s: s["jobs"]["pages-deploy"].__setitem__(
            "if", normalized(s["jobs"]["pages-deploy"]["if"]).replace("inputs.deploy_pages == true", "inputs.deploy_netlify == true"))
        for name, mutate in mutations.items():
            spec = load()
            mutate(spec)
            with self.subTest(name=name):
                self.assertNotEqual([], check_ci(spec), name)


if __name__ == "__main__":
    unittest.main()

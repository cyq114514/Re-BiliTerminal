#!/usr/bin/env python3
"""Static security contract for the split CI / Release / Deploy control plane.

Uses PyYAML BaseLoader so the Actions key ``on`` and string booleans stay literal.
Only fixed diagnostic text is printed; never credentials or workflow payloads.
"""
from pathlib import Path
import sys

import yaml

TRUSTED_REPO = "cyq114514/Re-BiliTerminal"
SIGNING_SECRETS = (
    "KEYSTORE_B64", "KEY_PASSWORD", "ALIAS_NAME", "ALIAS_PASSWORD",
    "BGM_PROXY_AUTH", "BGM_RB_SECRET", "DANDAN_APP_ID", "DANDAN_APP_SECRET",
)
RELEASE_SECRETS = set(SIGNING_SECRETS)
DEPLOY_ALLOWED_SECRETS = {"secrets.NETLIFY_AUTH_TOKEN", "secrets.NETLIFY_SITE_ID"}
ALLOWED_DEPLOY_INPUTS = {"deploy_netlify", "deploy_pages", "target_tag"}
REQUIRED_SCRIPTS = (
    "scripts/check-env.sh", "scripts/check-repo.sh", "scripts/check-links.sh",
    "scripts/validate-ci.sh", "scripts/check-tests.sh",
)


def load(path):
    return yaml.load(Path(path).read_text(encoding="utf-8"), Loader=yaml.BaseLoader)


def walk(value, path=()):
    if isinstance(value, dict):
        for key, item in value.items():
            yield path + (str(key),), key, item
            yield from walk(item, path + (str(key),))
    elif isinstance(value, list):
        for index, item in enumerate(value):
            yield path + (str(index),), index, item
            yield from walk(item, path + (str(index),))


def text_of(value):
    return str(value)


def strings_with_secrets(spec):
    hits = []
    for path, key, value in walk(spec):
        if not isinstance(value, (str, int, float, bool)) or isinstance(value, (dict, list)):
            continue
        text = str(value)
        if "secrets." in text:
            hits.append((path, text))
    return hits


def all_runs(spec):
    text = []
    for job in spec.get("jobs", {}).values():
        if not isinstance(job, dict):
            continue
        for step in job.get("steps", []):
            if isinstance(step, dict) and isinstance(step.get("run"), str):
                text.append(step["run"])
    return "\n".join(text)


def job_steps(spec, job_name):
    job = spec.get("jobs", {}).get(job_name)
    return job.get("steps", []) if isinstance(job, dict) else []


def find_step(spec, job_name, needle):
    for step in job_steps(spec, job_name):
        if needle in text_of(step.get("run", "")) or needle in text_of(step.get("name", "")):
            return step
    return None


def checkout_steps(spec):
    result = []
    for job_name, job in spec.get("jobs", {}).items():
        if not isinstance(job, dict):
            continue
        for step in job.get("steps", []):
            if isinstance(step, dict) and str(step.get("uses", "")).startswith("actions/checkout@"):
                result.append((job_name, step))
    return result


def require(condition, errors, message):
    if not condition:
        errors.append(message)


def check_checkout_persistence(spec, errors, label):
    for _job, step in checkout_steps(spec):
        opts = step.get("with") if isinstance(step.get("with"), dict) else {}
        require(str(opts.get("persist-credentials", "")).lower() == "false", errors,
                "%s: checkout must set persist-credentials: false" % label)


def check_no_continue_on_error(spec, errors, label):
    for path, key, value in walk(spec):
        if str(key) == "continue-on-error" and str(value).lower() == "true":
            errors.append("%s: continue-on-error is forbidden" % label)


def check_ci(spec, errors):
    label = "ci.yml"
    triggers = spec.get("on") if isinstance(spec.get("on"), dict) else {}
    require(set(triggers) == {"push", "pull_request", "schedule", "workflow_dispatch"},
            errors, label + ": unexpected trigger set")
    push = triggers.get("push") if isinstance(triggers.get("push"), dict) else {}
    require(set(push) == {"branches"} and push.get("branches") == ["main"], errors,
            label + ": push must be main branches only (no tags)")
    dispatch = triggers.get("workflow_dispatch") if isinstance(triggers.get("workflow_dispatch"), dict) else {}
    inputs = dispatch.get("inputs") if isinstance(dispatch.get("inputs"), dict) else {}
    require(set(inputs) == {"ui_devices"}, errors,
            label + ": workflow_dispatch must only expose ui_devices")
    require(spec.get("permissions") == {"contents": "read"}, errors,
            label + ": workflow permissions must be contents: read")
    require(not strings_with_secrets(spec), errors, label + ": must not reference secrets")
    require("github.token" not in str(spec) and "GH_TOKEN" not in str(spec), errors,
            label + ": ordinary CI must not receive a GitHub token")
    jobs = spec.get("jobs") if isinstance(spec.get("jobs"), dict) else {}
    forbidden = {"test-apk", "release", "deploy-site", "pages-deploy"}
    require(not (forbidden & set(jobs)), errors, label + ": signing/release/deploy jobs must be removed")
    require({"checks", "build", "unit-test", "ui-prepare", "ui-smoke", "cache-pilot"} <= set(jobs),
            errors, label + ": ordinary CI jobs missing")
    for name, job in jobs.items():
        if not isinstance(job, dict):
            continue
        perms = job.get("permissions")
        if isinstance(perms, dict):
            require(all("write" not in str(v) for v in perms.values()), errors,
                    label + ": job %s must not request write permissions" % name)
        require("secrets." not in str(job), errors,
                label + ": job %s must not reference secrets" % name)
    check_checkout_persistence(spec, errors, label)
    check_no_continue_on_error(spec, errors, label)
    helper = find_step(spec, "checks", "scripts/validate-ci.sh")
    require(helper is not None, errors, label + ": checks job must run validate-ci.sh")
    require("scripts/release" in all_runs(spec), errors,
            label + ": checks job must run release contract tests")


def check_release(spec, errors):
    label = "release.yml"
    require(spec.get("name") == "Release", errors, label + ": name must be Release")
    triggers = spec.get("on") if isinstance(spec.get("on"), dict) else {}
    require(set(triggers) == {"push", "workflow_call"}, errors,
            label + ": triggers must be only push(tags) and workflow_call")
    push = triggers.get("push") if isinstance(triggers.get("push"), dict) else {}
    require(set(push) == {"tags"} and push.get("tags") == ["v*"], errors,
            label + ": push must be tag v* only")
    call = triggers.get("workflow_call") if isinstance(triggers.get("workflow_call"), dict) else {}
    call_inputs = call.get("inputs") if isinstance(call.get("inputs"), dict) else {}
    require(set(call_inputs) == {"mode", "tag"}, errors,
            label + ": workflow_call inputs must be mode and tag")
    for name in ("mode", "tag"):
        item = call_inputs.get(name) if isinstance(call_inputs.get(name), dict) else {}
        require(str(item.get("required", "")).lower() == "true", errors,
                label + ": workflow_call input %s must be required" % name)
    require(spec.get("permissions") == {"contents": "read"}, errors,
            label + ": workflow permissions must be contents: read")
    jobs = spec.get("jobs") if isinstance(spec.get("jobs"), dict) else {}
    require({"preflight", "checks", "unit-test", "release"} <= set(jobs), errors,
            label + ": required jobs missing")
    for path, text in strings_with_secrets(spec):
        require(path and path[0] == "jobs" and path[1] == "release", errors,
                label + ": secrets may only be referenced in release job")
        require(not str(path[:3]) or path[1] == "release", errors, label + ": secret scope")
    for secret in RELEASE_SECRETS:
        require("secrets." + secret in str(spec), errors,
                label + ": release secret %s missing" % secret)
    require(not {"test-apk"} & set(jobs), errors, label + ": test-apk is forbidden")
    preflight = jobs.get("preflight") if isinstance(jobs.get("preflight"), dict) else {}
    require(preflight.get("permissions") == {"contents": "read", "actions": "read"}, errors,
            label + ": preflight must be read-only with actions: read")
    require("secrets." not in str(preflight), errors, label + ": preflight must not use secrets")
    require("scripts/release/release_gate.py" in all_runs({**spec, "jobs": {"preflight": preflight}}),
            errors, label + ": preflight must call release_gate.py")
    require("${{ github.token }}" in str(preflight), errors,
            label + ": preflight must use github.token for read-only API checks")
    release = jobs.get("release") if isinstance(jobs.get("release"), dict) else {}
    needs = release.get("needs") if isinstance(release.get("needs"), list) else []
    require({"preflight", "checks", "unit-test"} <= set(needs), errors,
            label + ": release must need preflight, checks and unit-test")
    require(release.get("permissions") == {"contents": "write"}, errors,
            label + ": release job must have contents: write")
    checkouts = [s for n, s in checkout_steps(spec) if n == "release"]
    require(len(checkouts) == 1, errors, label + ": release needs one checkout")
    if checkouts:
        opts = checkouts[0].get("with") if isinstance(checkouts[0].get("with"), dict) else {}
        require(opts.get("ref") == "${{ needs.preflight.outputs.tag_sha }}", errors,
                label + ": release checkout must pin preflight tag_sha")
    for job_name in ("checks", "unit-test"):
        step_checkouts = [s for n, s in checkout_steps(spec) if n == job_name]
        require(len(step_checkouts) == 1, errors, label + ": %s needs one checkout" % job_name)
        if step_checkouts:
            opts = step_checkouts[0].get("with") if isinstance(step_checkouts[0].get("with"), dict) else {}
            require(opts.get("ref") == "${{ needs.preflight.outputs.tag_sha }}", errors,
                    label + ": %s checkout must pin preflight tag_sha" % job_name)
    names = [str(s.get("name", "")) for s in job_steps(spec, "release") if isinstance(s, dict)]
    prewarm_idx = next((i for i, n in enumerate(names) if "预解析 Release 依赖" in n), -1)
    secrets_idx = next((i for i, n in enumerate(names) if "写入构建配置" in n), -1)
    require(prewarm_idx >= 0 and secrets_idx > prewarm_idx, errors,
            label + ": dependencies must resolve before secrets are written")
    require(any("if" in s and "always()" in str(s.get("if")) and
                "rm -f" in str(s.get("run", "")) and "local.properties" in str(s.get("run", ""))
                for s in job_steps(spec, "release") if isinstance(s, dict)), errors,
            label + ": release must clean local.properties in always() step")
    require(any(str(s.get("uses", "")).startswith("actions/upload-artifact@") and
                str((s.get("with") or {}).get("retention-days", "")) == "1"
                for s in job_steps(spec, "release") if isinstance(s, dict)), errors,
            label + ": release artifact must expire in 1 day")
    release_text = str(release)
    for needle in ("scripts/check-release.sh", "apksigner", "mipmap/tutorial_", "update.json",
                   "versionCode", "scripts/ijk-api19/verify-ijk-package.py"):
        require(needle in release_text, errors, label + ": release verification missing %s" % needle)
    require("scripts/validate-ci.sh" in all_runs({**spec, "jobs": {"checks": jobs.get("checks", {})}}),
            errors, label + ": checks job must run validate-ci.sh")
    require(":app:testDebugUnitTest" in all_runs({**spec, "jobs": {"unit-test": jobs.get("unit-test", {})}}),
            errors, label + ": unit-test job must run JVM tests")
    require("scripts/release" in all_runs({**spec, "jobs": {"checks": jobs.get("checks", {})}}),
            errors, label + ": checks job must run release contract tests")
    check_checkout_persistence(spec, errors, label)
    check_no_continue_on_error(spec, errors, label)


def is_job_condition(job, *needles):
    condition = str(job.get("if", ""))
    return all(needle in condition for needle in needles)


def check_deploy_site(spec, errors):
    label = "deploy-site.yml"
    triggers = spec.get("on") if isinstance(spec.get("on"), dict) else {}
    require(set(triggers) == {"workflow_run", "workflow_dispatch"}, errors,
            label + ": triggers must be workflow_run + workflow_dispatch")
    run = triggers.get("workflow_run") if isinstance(triggers.get("workflow_run"), dict) else {}
    require(run.get("workflows") == ["Release"] and run.get("types") == ["completed"], errors,
            label + ": must bind completed Release workflow")
    dispatch = triggers.get("workflow_dispatch") if isinstance(triggers.get("workflow_dispatch"), dict) else {}
    inputs = dispatch.get("inputs") if isinstance(dispatch.get("inputs"), dict) else {}
    require(set(inputs) == ALLOWED_DEPLOY_INPUTS, errors,
            label + ": manual deploy inputs must be explicit deploy_netlify/deploy_pages/target_tag")
    require(spec.get("permissions") == {"contents": "read"}, errors,
            label + ": workflow permissions must be contents: read")
    spec_text = str(spec)
    for secret in SIGNING_SECRETS:
        require(secret not in spec_text, errors, label + ": signing/business secret %s forbidden" % secret)
    for _path, text in strings_with_secrets(spec):
        for token in text.split():
            if token.startswith("secrets."):
                require(token in DEPLOY_ALLOWED_SECRETS, errors,
                        label + ": unauthorized secret reference")
    jobs = spec.get("jobs") if isinstance(spec.get("jobs"), dict) else {}
    require(set(jobs) == {"deploy-netlify", "deploy-pages"}, errors,
            label + ": jobs must be exactly deploy-netlify and deploy-pages")
    netlify = jobs.get("deploy-netlify") if isinstance(jobs.get("deploy-netlify"), dict) else {}
    require(is_job_condition(netlify, "github.repository == '" + TRUSTED_REPO + "'",
                             "github.event_name == 'workflow_run'",
                             "github.event.workflow_run.conclusion == 'success'",
                             "github.event.workflow_run.event == 'push'",
                             "startsWith(github.event.workflow_run.head_branch, 'v')",
                             "github.event_name == 'workflow_dispatch'",
                             "github.ref == 'refs/heads/main'",
                             "inputs.deploy_netlify == true"), errors,
            label + ": netlify auto/manual conditions incomplete")
    require(not (isinstance(netlify.get("permissions"), dict) and
                 any("write" in str(v) for v in netlify["permissions"].values())), errors,
            label + ": deploy-netlify must not request write permissions")
    netlify_steps = [s for s in job_steps(spec, "deploy-netlify") if isinstance(s, dict)]
    install_idx = next((i for i, s in enumerate(netlify_steps)
                        if "npm install --global netlify-cli" in str(s.get("run", ""))), -1)
    deploy_idx = next((i for i, s in enumerate(netlify_steps)
                       if "netlify deploy" in str(s.get("run", ""))), -1)
    require(install_idx >= 0 and deploy_idx > install_idx, errors,
            label + ": netlify-cli install must precede deploy")
    if 0 <= deploy_idx:
        deploy_step = netlify_steps[deploy_idx]
        env = deploy_step.get("env") if isinstance(deploy_step.get("env"), dict) else {}
        require(env.get("NETLIFY_AUTH_TOKEN") == "${{ secrets.NETLIFY_AUTH_TOKEN }}" and
                env.get("NETLIFY_SITE_ID") == "${{ secrets.NETLIFY_SITE_ID }}", errors,
                label + ": netlify secrets must be step-scoped")
    if 0 <= install_idx:
        require("secrets." not in str(netlify_steps[install_idx]), errors,
                label + ": netlify-cli install must run before secrets are injected")
    netlify_text = str(netlify)
    for needle in ("scripts/site/should-deploy.sh", "scripts/site/assemble.sh",
                   "deploy-manifest.json", "gh release list"):
        require(needle in netlify_text, errors, label + ": netlify cadence logic missing %s" % needle)
    pages = jobs.get("deploy-pages") if isinstance(jobs.get("deploy-pages"), dict) else {}
    require(is_job_condition(pages, "github.repository == '" + TRUSTED_REPO + "'",
                             "github.event_name == 'workflow_run'",
                             "github.event.workflow_run.conclusion == 'success'",
                             "github.event.workflow_run.event == 'push'",
                             "startsWith(github.event.workflow_run.head_branch, 'v')",
                             "github.event_name == 'workflow_dispatch'",
                             "github.ref == 'refs/heads/main'",
                             "inputs.deploy_pages == true"), errors,
            label + ": pages auto/manual conditions incomplete")
    perms = pages.get("permissions") if isinstance(pages.get("permissions"), dict) else {}
    require(perms == {"contents": "read", "pages": "write", "id-token": "write"}, errors,
            label + ": pages job permissions incorrect")
    env = pages.get("environment") if isinstance(pages.get("environment"), dict) else {}
    require(env.get("name") == "github-pages", errors, label + ": pages environment required")
    pages_text = str(pages)
    for needle in ("gh release download", "update.json", "scripts/site/assemble.sh pages",
                   "actions/upload-pages-artifact@", "actions/deploy-pages@"):
        require(needle in pages_text, errors, label + ": pages deploy missing %s" % needle)
    check_checkout_persistence(spec, errors, label)
    check_no_continue_on_error(spec, errors, label)


def check_release_admin(spec, errors):
    label = "release-authorized.yml"
    triggers = spec.get("on") if isinstance(spec.get("on"), dict) else {}
    require(set(triggers) == {"workflow_dispatch"}, errors,
            label + ": only workflow_dispatch is allowed")
    dispatch = triggers.get("workflow_dispatch") if isinstance(triggers.get("workflow_dispatch"), dict) else {}
    inputs = dispatch.get("inputs") if isinstance(dispatch.get("inputs"), dict) else {}
    require(set(inputs) == {"action", "tag", "confirm_tag", "reason"}, errors,
            label + ": inputs must be action/tag/confirm_tag/reason")
    for name in ("action", "tag", "confirm_tag", "reason"):
        item = inputs.get(name) if isinstance(inputs.get(name), dict) else {}
        require(str(item.get("required", "")).lower() == "true", errors,
                label + ": input %s must be required" % name)
    action_input = inputs.get("action") if isinstance(inputs.get("action"), dict) else {}
    require(action_input.get("type") == "choice" and action_input.get("options") == ["reissue", "rollback"],
            errors, label + ": action must be reissue/rollback choice")
    require(spec.get("permissions") == {"contents": "read"}, errors,
            label + ": workflow permissions must be contents: read")
    require(not strings_with_secrets(spec), errors,
            label + ": must not directly reference secrets; only inherit into reusable release")
    spec_text = str(spec)
    for secret in SIGNING_SECRETS:
        require(secret not in spec_text, errors, label + ": secret name %s not allowed here" % secret)
    jobs = spec.get("jobs") if isinstance(spec.get("jobs"), dict) else {}
    require(set(jobs) == {"authorize", "reissue", "rollback"}, errors,
            label + ": jobs must be authorize/reissue/rollback")
    authorize = jobs.get("authorize") if isinstance(jobs.get("authorize"), dict) else {}
    require(authorize.get("permissions") == {"contents": "read", "actions": "read"}, errors,
            label + ": authorize job must be read-only with actions: read")
    auth_runs = all_runs({**spec, "jobs": {"authorize": authorize}})
    require("scripts/release/release_gate.py admin" in auth_runs, errors,
            label + ": authorize must run release_gate.py admin")
    for var in ("ACTION", "INPUT_TAG", "CONFIRM_TAG", "REASON"):
        require(var in str(authorize), errors, label + ": authorize env missing %s" % var)
    reissue = jobs.get("reissue") if isinstance(jobs.get("reissue"), dict) else {}
    require(reissue.get("uses") == "./.github/workflows/release.yml", errors,
            label + ": reissue must call reusable Release workflow")
    with_opts = reissue.get("with") if isinstance(reissue.get("with"), dict) else {}
    require(with_opts.get("mode") == "reissue" and
            with_opts.get("tag") == "${{ needs.authorize.outputs.tag }}", errors,
            label + ": reissue must pass verified mode/tag")
    require(reissue.get("secrets") == "inherit", errors, label + ": reissue must inherit secrets")
    require("inputs.action == 'reissue'" in str(reissue.get("if", "")), errors,
            label + ": reissue requires explicit action input")
    require(reissue.get("permissions") == {"contents": "write"}, errors,
            label + ": reissue needs job-scoped contents: write")
    rollback = jobs.get("rollback") if isinstance(jobs.get("rollback"), dict) else {}
    require("inputs.action == 'rollback'" in str(rollback.get("if", "")), errors,
            label + ": rollback requires explicit action input")
    require(rollback.get("permissions") == {"contents": "write"}, errors,
            label + ": rollback needs job-scoped contents: write")
    rollback_runs = all_runs({**spec, "jobs": {"rollback": rollback}})
    require("gh release edit" in rollback_runs and "--latest" in rollback_runs and
            "refs/heads/main" in str(rollback), errors,
            label + ": rollback must be main-guarded latest release edit")
    check_checkout_persistence(spec, errors, label)
    check_no_continue_on_error(spec, errors, label)


def validate_paths(root):
    root = Path(root)
    wf = root / ".github" / "workflows"
    errors = []
    required = ("ci.yml", "release.yml", "deploy-site.yml", "release-authorized.yml")
    for name in required:
        if not (wf / name).is_file():
            errors.append("missing .github/workflows/" + name)
    if errors:
        return errors
    checkers = {
        "ci.yml": check_ci,
        "release.yml": check_release,
        "deploy-site.yml": check_deploy_site,
        "release-authorized.yml": check_release_admin,
    }
    for name, checker in checkers.items():
        try:
            spec = load(wf / name)
        except Exception:
            errors.append("%s: invalid YAML" % name)
            continue
        if not isinstance(spec, dict):
            errors.append("%s: workflow must be a mapping" % name)
            continue
        checker(spec, errors)
    # Cross-file invariants.
    try:
        deploy = load(wf / "deploy-site.yml")
        triggers = deploy.get("on") if isinstance(deploy, dict) else None
        run = triggers.get("workflow_run") if isinstance(triggers, dict) else None
        require(isinstance(run, dict) and run.get("workflows") == ["Release"], errors,
                "deploy-site.yml: workflow_run must bind Release")
    except Exception:
        pass
    return sorted(set(errors))


def main(argv=None):
    root = (argv or sys.argv[1:] or ["."])[0]
    errors = validate_paths(root)
    if errors:
        for item in errors:
            print("[FAIL] " + item)
        return 1
    print("[ OK ] CI/Release/Deploy security contracts verified")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

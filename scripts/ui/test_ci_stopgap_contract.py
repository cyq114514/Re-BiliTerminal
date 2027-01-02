"""Semantic offline contract for the #355 minimal security stopgap.

Evaluates the real YAML if-expressions from ci.yml over all 8192
bit-vectors of 13 event/context dimensions (2048 distinct context classes),
models workflow/job permission inheritance, and checks actual executable step
lines instead of keyword substrings. This covers expected condition behavior;
it is not 8192 independent real events nor a complete GitHub Actions
expression-semantics proof. YAML ``if`` guards remain defense-in-depth only;
real isolation still requires protected Environments, Rulesets and secrets
migration.
"""
import itertools
from pathlib import Path
import re
import unittest

import yaml

ROOT = Path(__file__).resolve().parents[2]
CI = ROOT / ".github" / "workflows" / "ci.yml"
REPO = "cyq114514/Re-BiliTerminal"
ORDINARY_JOBS = {"checks", "build", "unit-test", "lint-report", "site-test", "ui-prepare", "ui-smoke", "cache-pilot"}
EXPECTED_JOBS = ORDINARY_JOBS | {"release", "deploy-site", "pages-deploy"}
PRIVILEGED_JOBS = {"release", "deploy-site", "pages-deploy"}
SECRET_WORD_RE = re.compile(
    r"(?i)\bsecrets\b|github\s*(?:\.\s*token\b|\[\s*['\"]token['\"]\s*\])|\bGH_TOKEN\b")
FORBIDDEN_SECRET_FORM_RE = re.compile(r"(?i)toJSON\s*\(\s*secrets|secrets\s*\[")
ASSIGNMENT_RE = re.compile(
    r"^(?:[A-Za-z_][A-Za-z0-9_]*=(?:\"[^\"]*\"|'[^']*'|[^\s\"']+)\s+)+")


class ExprError(ValueError):
    pass


TOKEN_RE = re.compile(
    r"\s*(?:(?P<op>\|\||&&|==|!=|<=|>=|[!()<>,])"
    r"|(?P<string>'(?:[^']|'')*')"
    r"|(?P<number>[0-9]+(?:\.[0-9]+)?)"
    r"|(?P<ident>[A-Za-z_][A-Za-z0-9_]*(?:\.[A-Za-z_][A-Za-z0-9_]*)*))"
)


def as_expression(text):
    value = str(text).strip()
    if value.startswith("${{") and value.endswith("}}"):
        value = value[3:-2].strip()
    return value


def tokenize(text):
    tokens = []
    pos = 0
    text = as_expression(text)
    while pos < len(text):
        match = TOKEN_RE.match(text, pos)
        if not match:
            raise ExprError("invalid expression token")
        pos = match.end()
        kind = match.lastgroup
        value = match.group(kind)
        if kind == "string":
            value = value[1:-1].replace("''", "'")
        elif kind == "number":
            value = float(value) if "." in value else int(value)
        tokens.append((kind, value))
    tokens.append(("eof", None))
    return tokens


class Parser:
    def __init__(self, text):
        self.tokens = tokenize(text)
        self.pos = 0

    def peek(self):
        return self.tokens[self.pos]

    def take(self):
        token = self.tokens[self.pos]
        self.pos += 1
        return token

    def accept(self, kind, value=None):
        k, v = self.peek()
        if k == kind and (value is None or v == value):
            self.pos += 1
            return True
        return False

    def expect(self, kind, value=None):
        if not self.accept(kind, value):
            raise ExprError("unexpected token")

    def parse(self):
        node = self.parse_or()
        if self.peek()[0] != "eof":
            raise ExprError("trailing tokens")
        return node

    def parse_or(self):
        node = self.parse_and()
        while self.accept("op", "||"):
            node = ("or", node, self.parse_and())
        return node

    def parse_and(self):
        node = self.parse_eq()
        while self.accept("op", "&&"):
            node = ("and", node, self.parse_eq())
        return node

    def parse_eq(self):
        node = self.parse_not()
        while True:
            if self.accept("op", "=="):
                node = ("eq", node, self.parse_not())
            elif self.accept("op", "!="):
                node = ("ne", node, self.parse_not())
            else:
                return node

    def parse_not(self):
        if self.accept("op", "!"):
            return ("not", self.parse_not())
        return self.parse_primary()

    def parse_primary(self):
        kind, value = self.take()
        if kind == "op" and value == "(":
            node = self.parse_or()
            self.expect("op", ")")
            return node
        if kind in ("string", "number"):
            return ("lit", value)
        if kind != "ident":
            raise ExprError("unexpected literal")
        if value in ("true", "false", "null"):
            return ("lit", {"true": True, "false": False, "null": None}[value])
        if self.accept("op", "("):
            args = []
            if not self.accept("op", ")"):
                while True:
                    args.append(self.parse_or())
                    if self.accept("op", ","):
                        continue
                    self.expect("op", ")")
                    break
            return ("call", value, args)
        return ("path", value.split("."))


def parse_expr(text):
    return Parser(text).parse()


def truthy(value):
    if value is None or value is False:
        return False
    if isinstance(value, (int, float)) and value == 0:
        return False
    if isinstance(value, str) and value == "":
        return False
    return True


def evaluate(node, ctx):
    kind = node[0]
    if kind == "lit":
        return node[1]
    if kind == "path":
        current = ctx
        for part in node[1]:
            if not isinstance(current, dict) or part not in current:
                return None
            current = current[part]
        return current
    if kind == "not":
        return not truthy(evaluate(node[1], ctx))
    if kind == "and":
        left = evaluate(node[1], ctx)
        return left if not truthy(left) else evaluate(node[2], ctx)
    if kind == "or":
        left = evaluate(node[1], ctx)
        return left if truthy(left) else evaluate(node[2], ctx)
    if kind in ("eq", "ne"):
        left = evaluate(node[1], ctx)
        right = evaluate(node[2], ctx)
        # GitHub compares booleans only with booleans; avoid Python True == 1.
        if isinstance(left, bool) != isinstance(right, bool):
            equal = False
        else:
            equal = left == right
        return equal if kind == "eq" else not equal
    if kind == "call":
        name, args = node[1], node[2]
        if name == "always":
            if args:
                raise ExprError("always() takes no arguments")
            return True
        if name == "startsWith":
            if len(args) != 2:
                raise ExprError("startsWith() takes two arguments")
            left, right = evaluate(args[0], ctx), evaluate(args[1], ctx)
            return isinstance(left, str) and isinstance(right, str) and left.startswith(right)
        raise ExprError("unsupported function " + name)
    raise ExprError("invalid AST")


def expr_truth(text, ctx):
    return truthy(evaluate(parse_expr(text), ctx))


def contains_always(node):
    if node[0] == "call" and node[1] == "always":
        return True
    return any(contains_always(child) for child in node[1:] if isinstance(child, tuple))


def walk(value, path=()):
    if isinstance(value, dict):
        for key, item in value.items():
            yield path + (str(key),), str(key), item
            yield from walk(item, path + (str(key),))
    elif isinstance(value, list):
        for index, item in enumerate(value):
            yield path + (str(index),), str(index), item
            yield from walk(item, path + (str(index),))


def load():
    return yaml.load(CI.read_text(encoding="utf-8"), Loader=yaml.BaseLoader)


def steps(spec, job):
    return [s for s in spec["jobs"][job].get("steps", []) if isinstance(s, dict)]


def logical_lines(run):
    joined = re.sub(r"\\\r?\n\s*", " ", str(run))
    lines = []
    for raw in joined.splitlines():
        line = raw.strip()
        if not line or line.startswith("#"):
            continue
        lines.append(line)
    return lines


def command_head(line):
    rest = line
    while True:
        match = ASSIGNMENT_RE.match(rest)
        if not match or not match.group(0):
            break
        rest = rest[match.end():]
    return re.sub(r"^(?:!\s+|if\s+|then\s+|else\s+|do\s+)+", "", rest)


def shell_segments(line):
    return [part.strip() for part in re.split(r"&&|\|\||[;|]", line) if part.strip()]


def actual_command(run, pattern):
    regex = re.compile(pattern)
    for line in logical_lines(run):
        for segment in shell_segments(line):
            head = command_head(segment)
            if re.match(r"^(?:echo|printf|:|true|false)\b", head):
                continue
            if regex.search(segment):
                return True
    return False


def action_ref(uses):
    if not isinstance(uses, str):
        return ""
    return uses.split("@", 1)[0].strip().lower()


def action_repo(uses):
    ref = action_ref(uses)
    parts = ref.split("/")
    return "/".join(parts[:2]) if len(parts) >= 2 else ref


def has_masked_gate(run):
    patterns = (
        r"\./scripts/check-release\.sh", r"\$APKSIGNER\"?\s+verify", r"dump badging",
        r"dump resources", r"verify-ijk-package\.py", r"release-lookup\.py",
        r"gh release (?:create|upload|edit)", r"scripts/site/should-deploy\.sh",
        r"scripts/site/assemble\.sh", r"netlify deploy", r"gh release download",
    )
    for line in logical_lines(run):
        if re.search(r"(\|\|\s*true|continue-on-error|!\s*true)", line):
            if any(re.search(p, line) for p in patterns):
                return True
    return False


def normalized_permissions(value):
    if isinstance(value, dict):
        out = {}
        for key, access in value.items():
            key, access = str(key), str(access)
            if access not in ("read", "write", "none"):
                raise ExprError("invalid permission access")
            out[key] = access
        return out
    if isinstance(value, str):
        if value == "write-all":
            return {"__all__": "write"}
        if value == "read-all":
            return {"__all__": "read"}
    raise ExprError("invalid permissions shape")


def check_permissions(spec):
    problems = []
    top = spec.get("permissions")
    if isinstance(top, dict) or isinstance(top, str):
        try:
            if normalized_permissions(top) != {"contents": "read"}:
                problems.append("workflow permissions must be exactly contents: read")
        except ExprError:
            problems.append("invalid workflow permissions")
    else:
        problems.append("missing workflow permissions")
    for job_name, job in spec.get("jobs", {}).items():
        try:
            if "permissions" in job:
                effective = normalized_permissions(job["permissions"])
                explicit = True
            else:
                effective = normalized_permissions(top)
                explicit = False
        except ExprError:
            problems.append("invalid permissions in " + job_name)
            continue
        if job_name in ORDINARY_JOBS or job_name == "deploy-site":
            expected = {"contents": "read"}
            if effective != expected:
                problems.append("unexpected permissions in " + job_name)
            if job_name == "deploy-site" and explicit and effective != expected:
                problems.append("deploy-site must not add write permissions")
        elif job_name == "release":
            if effective != {"contents": "write"} or not explicit:
                problems.append("release permissions must be job-scoped contents: write")
        elif job_name == "pages-deploy":
            if effective != {"contents": "read", "pages": "write", "id-token": "write"}:
                problems.append("pages-deploy permissions changed")
    return problems


def check_triggers(spec):
    problems = []
    triggers = spec.get("on")
    if not isinstance(triggers, dict):
        return ["missing on trigger map"]
    if set(triggers) != {"push", "pull_request", "schedule", "workflow_dispatch"}:
        problems.append("unexpected trigger set")
    push = triggers.get("push") if isinstance(triggers.get("push"), dict) else {}
    if push.get("branches") != ["main"] or push.get("tags") != ["v*"]:
        problems.append("push branches/tags changed")
    if set(push) != {"branches", "tags"}:
        problems.append("unexpected push trigger keys")
    pr = triggers.get("pull_request") if isinstance(triggers.get("pull_request"), dict) else {}
    if pr.get("branches") != ["main"]:
        problems.append("pull_request branches must be exactly main")
    if "paths-ignore" in pr or "paths" in pr:
        problems.append("PR paths must never suppress L1")
    if set(pr) != {"branches"}:
        problems.append("unexpected pull_request trigger keys")
    dispatch = triggers.get("workflow_dispatch") if isinstance(triggers.get("workflow_dispatch"), dict) else {}
    inputs = dispatch.get("inputs") if isinstance(dispatch.get("inputs"), dict) else {}
    if set(inputs) != {"ui_devices", "deploy_netlify", "deploy_pages"}:
        problems.append("workflow_dispatch inputs changed")
    for name in ("deploy_netlify", "deploy_pages"):
        item = inputs.get(name) if isinstance(inputs.get(name), dict) else {}
        if item.get("type") != "boolean" or str(item.get("default", "")).lower() != "false":
            problems.append("deploy input must be boolean default false: " + name)
    return problems


def check_secrets_and_tokens(spec):
    problems = []
    for path, key, value in walk(spec):
        if not isinstance(value, str):
            continue
        if FORBIDDEN_SECRET_FORM_RE.search(value):
            problems.append("forbidden secret form at " + "/".join(path))
        if SECRET_WORD_RE.search(value):
            if len(path) < 2 or path[0] != "jobs" or path[1] not in PRIVILEGED_JOBS:
                problems.append("secret/token outside privileged job at " + "/".join(path))
    return sorted(set(problems))


def build_context(bits):
    (repo_trusted, event_push, event_dispatch, event_pull_request,
     ref_is_tag, ref_v_prefix, ref_is_main, created, forced, deleted,
     input_netlify, input_pages, release_success) = bits
    if ref_is_tag:
        ref = "refs/tags/v1.6.1" if ref_v_prefix else "refs/tags/not-a-release"
        ref_type = "tag"
    elif ref_is_main:
        ref = "refs/heads/main"
        ref_type = "branch"
    else:
        ref = "refs/heads/feature"
        ref_type = "branch"
    if event_push:
        event_name = "push"
    elif event_dispatch:
        event_name = "workflow_dispatch"
    elif event_pull_request:
        event_name = "pull_request"
    else:
        event_name = "schedule"
    return {
        "github": {
            "repository": REPO if repo_trusted else "untrusted/repo",
            "event_name": event_name,
            "ref_type": ref_type,
            "ref": ref,
            "event": {"created": created, "forced": forced, "deleted": deleted},
        },
        "inputs": {"deploy_netlify": input_netlify, "deploy_pages": input_pages},
        "needs": {"release": {"result": "success" if release_success else "failure"}},
    }


def expected_conditions(ctx):
    github = ctx["github"]
    trusted = github["repository"] == REPO
    tag_creation = (
        github["event_name"] == "push" and
        github["ref_type"] == "tag" and
        github["ref"].startswith("refs/tags/v") and
        github["event"]["created"] is True and
        github["event"]["forced"] is False and
        github["event"]["deleted"] is False
    )
    release = trusted and tag_creation
    netlify = trusted and (
        (tag_creation and ctx["needs"]["release"]["result"] == "success") or
        (github["event_name"] == "workflow_dispatch" and
         github["ref"] == "refs/heads/main" and
         ctx["inputs"]["deploy_netlify"] is True)
    )
    pages = trusted and (
        (tag_creation and ctx["needs"]["release"]["result"] == "success") or
        (github["event_name"] == "workflow_dispatch" and
         github["ref"] == "refs/heads/main" and
         ctx["inputs"]["deploy_pages"] is True)
    )
    return {"release": release, "deploy-site": netlify, "pages-deploy": pages}


def check_event_matrix(spec):
    """Evaluate actual YAML job if-expressions over all 2^13 = 8192 combinations."""
    problems = []
    jobs = spec.get("jobs", {})
    exprs = {}
    for job in ("release", "deploy-site", "pages-deploy"):
        node = jobs.get(job, {}).get("if")
        if not isinstance(node, str) or not node.strip():
            problems.append("missing if condition: " + job)
            continue
        try:
            exprs[job] = parse_expr(node)
        except ExprError:
            problems.append("invalid if expression: " + job)
    cleanup_nodes = []
    for step in steps(spec, "release"):
        if "清理临时凭据" in str(step.get("name", "")):
            raw = step.get("if")
            if not isinstance(raw, str):
                problems.append("cleanup if missing")
                continue
            try:
                node = parse_expr(raw)
            except ExprError:
                problems.append("invalid cleanup if")
                continue
            if not contains_always(node):
                problems.append("cleanup if must use always()")
            cleanup_nodes.append(node)
    if len(cleanup_nodes) != 1:
        problems.append("cleanup step missing or duplicated")
    evaluated = 0
    for bits in itertools.product((False, True), repeat=13):
        evaluated += 1
        ctx = build_context(bits)
        expected = expected_conditions(ctx)
        for job, node in exprs.items():
            try:
                got = truthy(evaluate(node, ctx))
            except ExprError:
                problems.append("if evaluation error: " + job)
                break
            if got != expected[job]:
                problems.append("event permission mismatch for " + job)
                break
        for node in cleanup_nodes:
            try:
                if not truthy(evaluate(node, ctx)):
                    problems.append("cleanup is not always executed")
            except ExprError:
                problems.append("cleanup evaluation error")
    if evaluated != 8192:
        problems.append("event matrix count mismatch")
    return sorted(set(problems))


def check_steps(spec):
    problems = []
    jobs = spec.get("jobs", {})
    if set(jobs) != EXPECTED_JOBS:
        problems.append("unexpected job set")
    if "test-apk" in str(spec):
        problems.append("signed test-apk must remain removed")
    for path, key, value in walk(spec):
        if key == "continue-on-error":
            problems.append("continue-on-error forbidden")
        if key == "permissions" and "write-all" in str(value):
            problems.append("write-all permissions forbidden")
    # Checkout persistence everywhere.
    for job_name, job in jobs.items():
        for step in job.get("steps", []):
            if isinstance(step, dict) and action_repo(step.get("uses")) == "actions/checkout":
                opts = step.get("with") if isinstance(step.get("with"), dict) else {}
                if str(opts.get("persist-credentials", "")).lower() != "false":
                    problems.append("checkout persists credentials in " + job_name)
    # Release job structure & serial concurrency.
    release = jobs.get("release", {})
    if release.get("needs") != ["build", "checks", "unit-test"]:
        problems.append("release needs changed")
    for serial_job in ("release", "deploy-site", "pages-deploy"):
        conc = jobs.get(serial_job, {}).get("concurrency")
        if (not isinstance(conc, dict) or not str(conc.get("group", "")).strip() or
                str(conc.get("cancel-in-progress", "")).lower() != "false"):
            problems.append("missing serial non-cancelling concurrency in " + serial_job)
    if "always()" in str(release.get("if", "")):
        problems.append("release if must not use always()")
    if "gh release view" in str(release):
        problems.append("release must use strict release-lookup, not gh release view")
    if "--clobber" in str(release):
        problems.append("--clobber is forbidden in release job")
    rel_steps = steps(spec, "release")
    # No hidden raw artifact/cache in release job.
    for step in rel_steps:
        uses = str(step.get("uses", ""))
        repo = action_repo(uses)
        ref = action_ref(uses)
        if repo in ("actions/upload-artifact", "actions/cache") or \
                ref == "gradle/actions/setup-gradle" or ref.startswith("gradle/actions/setup-gradle/"):
            problems.append("hidden artifact/cache step in release")
        if repo == "actions/setup-java":
            opts = step.get("with") if isinstance(step.get("with"), dict) else {}
            if "cache" in opts:
                problems.append("release Gradle cache must be absent")
    for job_name, job in jobs.items():
        for step in job.get("steps", []):
            if not isinstance(step, dict):
                continue
            uses = str(step.get("uses", ""))
            repo = action_repo(uses)
            ref = action_ref(uses)
            if repo == "actions/upload-artifact":
                opts = step.get("with") if isinstance(step.get("with"), dict) else {}
                path_text = str(opts.get("path", ""))
                if "app/build/outputs/apk/release" in path_text or "local.properties" in path_text:
                    problems.append("raw release/local.properties artifact upload")
            if repo == "actions/cache" or ref == "gradle/actions/setup-gradle" or \
                    ref.startswith("gradle/actions/setup-gradle/"):
                problems.append("hidden cache action in " + job_name)

    def named(needle, job="release"):
        return [s for s in steps(spec, job) if needle in str(s.get("name", ""))]

    # Precheck: strict state & latest-release lookup + real check-release invocation.
    precheck = named("发版前置校验")
    if len(precheck) != 1:
        problems.append("release precheck step missing")
    else:
        run = str(precheck[0].get("run", ""))
        if not actual_command(run, r'python3\s+-B\s+scripts/release-lookup\.py\s+release-state\s+"\$TAG"'):
            problems.append("precheck must run strict release-state lookup")
        if not actual_command(run, r'python3\s+-B\s+scripts/release-lookup\.py\s+latest-release'):
            problems.append("precheck must run strict latest-release lookup")
        if re.search(r"releases/latest[^\n]*\|\|\s*true", run):
            problems.append("precheck must not mask latest-release errors")
        if "ALLOW_INITIAL_RELEASE" not in run:
            problems.append("precheck must pass ALLOW_INITIAL_RELEASE explicitly")
        # The workflow invokes this script directly on a standalone line.
        # Match the entire command after assignments, never an argument or comment.
        if not any(ASSIGNMENT_RE.sub("", line) == "./scripts/check-release.sh"
                   for line in logical_lines(run)):
            problems.append("precheck must actually run check-release.sh")
        if not re.search(r'if \[ "\$STATE" != "absent" \]; then[\s\S]*?exit 1', run):
            problems.append("precheck must reject non-absent state")
        if has_masked_gate(run):
            problems.append("precheck gate masked")
    # Build / IJK / signature / resource checks use real commands.
    checks = {
        "构建 Release 包": [(r"\./gradlew\s+:app:assembleRelease", "release build")],
        "校验正式包只包含新版 IJK": [(r"python3\s+scripts/ijk-api19/verify-ijk-package\.py\s+\"\$APK\"\s+armeabi-v7a", "ijk verify")],
        "校验 Release 签名与 versionCode": [
            (r'"\$APKSIGNER"\s+verify\s+--print-certs\s+"\$APK"', "apksigner verify"),
            (r"8557d314271ee37733ea69000fd7136ec5e4470d1985e02ad454f05678ae9e75", "official cert pin"),
            (r"package: name='com\.RobinNotBad\.BiliClient\.re'", "applicationId verify"),
            (r"sdkVersion:'19'", "minSdk verify"),
            (r"targetSdkVersion:'26'", "targetSdk verify"),
            (r'"\$AAPT2"\s+dump\s+badging\s+"\$APK"', "versionCode badging"),
            (r'\[\s+"\$APK_CODE"\s+=\s+"\$EXPECTED_CODE"\s+\]', "versionCode equality"),
            (r'\[\s+"\$APK_VERSION_NAME"\s+=\s+"\$EXPECTED_VERSION_NAME"\s+\]', "versionName equality"),
        ],
        "release 资源冒烟（教程插图不可被裁）": [
            (r'"\$AAPT2"\s+dump\s+resources\s+"\$APK"', "resource dump"),
            (r"mipmap/tutorial_", "tutorial resource"),
            (r'\[\s+"\$N"\s+-ge\s+6\s+\]', "tutorial count"),
        ],
    }
    for name, patterns in checks.items():
        found = named(name)
        if len(found) != 1:
            problems.append("missing step: " + name)
            continue
        run = str(found[0].get("run", ""))
        for pattern, label in patterns:
            if not actual_command(run, pattern):
                problems.append("missing real command: " + label)
        if has_masked_gate(run):
            problems.append("masked gate in " + name)
    # Final release write step is fail-closed & atomic via Draft.
    attach = named("附加到 GitHub Release")
    if len(attach) != 1:
        problems.append("release attach step missing")
    else:
        run = str(attach[0].get("run", ""))
        if not actual_command(run, r'python3\s+-B\s+scripts/release-lookup\.py\s+tag-commit\s+"\$TAG"'):
            problems.append("attach must revalidate tag-commit")
        if not actual_command(run, r'python3\s+-B\s+scripts/release-lookup\.py\s+release-state\s+"\$TAG"'):
            problems.append("attach must revalidate release-state")
        if not actual_command(run, r'test\s+"\$\(git rev-parse HEAD\)"\s+=\s+"\$GITHUB_SHA"'):
            problems.append("attach must verify checked-out SHA")
        if not actual_command(run, r'if \[ "\$TAG_SHA" != "\$GITHUB_SHA" \]'):
            problems.append("attach must verify tag SHA equals GITHUB_SHA")
        if not re.search(r'if \[ "\$STATE" != "absent" \]; then[\s\S]*?exit 1', run):
            problems.append("attach must reject non-absent state")
        if not actual_command(run, r'if \[ "\$SHA256" != "\$VERIFIED_APK_SHA256" \]'):
            problems.append("attach must verify APK SHA256 matches verified build")
        if "VERSION_CODE:-0" in run or "// 0" in run:
            problems.append("attach must not fall back versionCode to 0")
        if not actual_command(run, r'gh release create\s+"\$TAG"\s+"/tmp/\$NAME".*--draft.*--verify-tag.*--target\s+"\$GITHUB_SHA"'):
            problems.append("attach must create Draft with --verify-tag and --target")
        if not actual_command(run, r'gh release upload\s+"\$TAG"\s+update\.json'):
            problems.append("attach must upload update.json without overwrite")
        if not actual_command(run, r'gh release edit\s+"\$TAG".*--draft=false'):
            problems.append("attach must publish Draft atomically with --draft=false")
        if actual_command(run, r"gh release upload\s+\"\$TAG\"\s+\"/tmp/\$NAME\"") or \
                actual_command(run, r"gh release upload.*--clobber") or \
                actual_command(run, r"gh release create.*--clobber") or \
                "gh release view" in run:
            problems.append("attach must not overwrite/clobber existing release")
        if not actual_command(run, r"grep\s+-q\s+\"unsigned\""):
            problems.append("attach must reject unsigned APK")
        if has_masked_gate(run):
            problems.append("masked gate in attach step")
    cleanup = named("清理临时凭据")
    if len(cleanup) != 1:
        problems.append("cleanup step missing")
    else:
        run = str(cleanup[0].get("run", ""))
        if not actual_command(run, r"rm -f -- local\.properties update\.json \"\$HOME/release\.jks\""):
            problems.append("cleanup must remove local.properties, update.json and keystore")
        if has_masked_gate(run):
            problems.append("cleanup masked")
    # Deploy jobs: real scripts + cadence.
    netlify = jobs.get("deploy-site", {})
    if netlify.get("needs") != ["release"]:
        problems.append("deploy-netlify needs changed")
    if not re.search(r"github\.repository == '" + re.escape(REPO) + r"'", str(netlify.get("if", ""))):
        problems.append("deploy-netlify repository guard missing")
    netlify_steps = steps(spec, "deploy-site")
    joined_netlify = "\n".join(str(s.get("run", "")) for s in netlify_steps)
    for pattern, label in (
        (r"\./scripts/site/should-deploy\.sh", "should-deploy gate"),
        (r"\./scripts/site/assemble\.sh\s+netlify\s+site-dist", "netlify assemble"),
        (r"netlify deploy\b[\s\S]*--prod", "netlify prod deploy"),
    ):
        if not actual_command(joined_netlify, pattern):
            problems.append("deploy-netlify missing real command: " + label)
    if has_masked_gate(joined_netlify):
        problems.append("deploy-netlify gate masked")
    pages = jobs.get("pages-deploy", {})
    if pages.get("needs") != ["release"]:
        problems.append("pages-deploy needs changed")
    if not re.search(r"github\.repository == '" + re.escape(REPO) + r"'", str(pages.get("if", ""))):
        problems.append("pages repository guard missing")
    pages_steps = steps(spec, "pages-deploy")
    pages_uses = [str(s.get("uses", "")) for s in pages_steps]
    joined_pages = "\n".join(str(s.get("run", "")) for s in pages_steps)
    for action in ("actions/upload-pages-artifact", "actions/deploy-pages"):
        if not any(action_repo(item) == action for item in pages_uses):
            problems.append("pages deploy action missing: " + action)
    for pattern, label in (
        (r'gh release download\s+"\$TAG"\s+--pattern\s+update\.json', "pages update download"),
        (r"\./scripts/site/assemble\.sh\s+pages\s+pages-dist", "pages assemble"),
    ):
        if not actual_command(joined_pages, pattern):
            problems.append("pages deploy missing real command: " + label)
    if has_masked_gate(joined_pages):
        problems.append("pages gate masked")
    # All runs: no gate masked with true/continue-on-error.
    for job_name, job in jobs.items():
        for step in job.get("steps", []):
            if isinstance(step, dict) and isinstance(step.get("run"), str):
                if has_masked_gate(step["run"]):
                    problems.append("gate masked in " + job_name)
    return sorted(set(problems))


def check_ci(spec):
    problems = []
    problems.extend(check_triggers(spec))
    problems.extend(check_permissions(spec))
    problems.extend(check_secrets_and_tokens(spec))
    problems.extend(check_event_matrix(spec))
    problems.extend(check_steps(spec))
    return sorted(set(problems))


class StopgapContractTests(unittest.TestCase):
    def test_current_ci_passes_8192_bit_vectors_2048_context_classes(self):
        spec = load()
        self.assertEqual([], check_ci(spec))
        # Re-run the matrix with an independent count/type-class assertion.
        count = 0
        contexts = set()
        for bits in itertools.product((False, True), repeat=13):
            count += 1
            ctx = build_context(bits)
            g = ctx["github"]
            contexts.add((
                g["repository"], g["event_name"], g["ref_type"], g["ref"],
                g["event"]["created"], g["event"]["forced"], g["event"]["deleted"],
                ctx["inputs"]["deploy_netlify"], ctx["inputs"]["deploy_pages"],
                ctx["needs"]["release"]["result"],
            ))
            expected = expected_conditions(ctx)
            for job in ("release", "deploy-site", "pages-deploy"):
                got = expr_truth(spec["jobs"][job]["if"], ctx)
                self.assertEqual(expected[job], got, (job, bits))
        self.assertEqual(8192, count)
        # 8192 bit-vectors collapse into 2048 distinct context classes, not 8192
        # independent real events and not a complete GitHub expression proof.
        self.assertEqual(2048, len(contexts))

    def test_site_offline_only(self):
        job = load()["jobs"]["site-test"]
        self.assertEqual("github.event_name == 'pull_request'", job["if"])
        self.assertEqual(["node --test scripts/test-site.mjs", "node scripts/test-console.mjs"],
                         job["steps"][-1]["run"].splitlines())

    def test_pr_lint_reports(self):
        job = load()["jobs"]["lint-report"]
        self.assertEqual("github.event_name == 'pull_request'", job["if"])
        scan, summary, upload = job["steps"][-3:]
        self.assertEqual("./gradlew :app:lintReportDebug --stacktrace", scan["run"])
        self.assertNotIn("if", scan)
        self.assertEqual("python3 scripts/ui/lint_report.py", summary["run"])
        self.assertEqual("always()", summary["if"])
        self.assertEqual("always()", upload["if"])
        self.assertEqual("actions/upload-artifact", action_repo(upload["uses"]))
        self.assertEqual("error", upload["with"]["if-no-files-found"])
        for extension in ("xml", "html"):
            self.assertIn("app/build/reports/lint-results-debug." + extension,
                          upload["with"]["path"].splitlines())

    def test_precheck_requires_script_as_command(self):
        script = "./scripts/check-release.sh"
        for fake in ("printf '%s' " + script, "env echo " + script,
                     "echo 'x; " + script + " '", "true # " + script):
            with self.subTest(fake=fake):
                spec = load()
                for step in steps(spec, "release"):
                    if script in step.get("run", ""):
                        step["run"] = step["run"].replace(script, fake)
                self.assertIn("precheck must actually run check-release.sh", check_steps(spec))

    def test_review_semantics_and_mutations_are_rejected(self):
        mutations = {}

        def add_condition_or_true(job):
            def mutate(spec):
                spec["jobs"][job]["if"] = str(spec["jobs"][job].get("if", "")) + " || true"
            return mutate

        for job in ("release", "deploy-site", "pages-deploy"):
            mutations["condition || true: " + job] = add_condition_or_true(job)

        def remove_tag_prefix(spec):
            spec["jobs"]["release"]["if"] = str(spec["jobs"]["release"]["if"]).replace(
                "startsWith(github.ref, 'refs/tags/v')", "true")
        mutations["remove tag prefix"] = remove_tag_prefix

        def remove_pages_needs(spec):
            spec["jobs"]["pages-deploy"].pop("needs", None)
        mutations["missing Pages needs"] = remove_pages_needs

        def deploy_default_true(spec):
            spec["on"]["workflow_dispatch"]["inputs"]["deploy_netlify"]["default"] = "true"
            spec["on"]["workflow_dispatch"]["inputs"]["deploy_pages"]["default"] = "true"
        mutations["deploy input default true"] = deploy_default_true

        def extra_contents_write(spec):
            spec["jobs"]["checks"]["permissions"] = {"contents": "write"}
        mutations["extra contents write ordinary job"] = extra_contents_write

        def extra_write_all(spec):
            spec["permissions"] = "write-all"
        mutations["write-all"] = extra_write_all

        def extra_deploy_write(spec):
            spec["jobs"]["deploy-site"]["permissions"] = {"contents": "write"}
        mutations["extra contents write deploy"] = extra_deploy_write

        def bracket_secret(spec):
            spec["jobs"]["checks"]["steps"][0]["env"] = {"X": "${{ secrets['KEYSTORE_B64'] }}"}
        mutations["bracket secret"] = bracket_secret

        def tojson_secret(spec):
            spec["jobs"]["checks"]["steps"][0]["env"] = {"X": "${{ toJSON(secrets) }}"}
        mutations["toJSON secrets"] = tojson_secret

        def token_ordinary(spec):
            spec["jobs"]["checks"]["steps"][0]["env"] = {"GH_TOKEN": "${{ github.token }}"}
        mutations["token in ordinary job"] = token_ordinary

        def bracket_token_ordinary(spec):
            spec["jobs"]["checks"]["steps"][0]["env"] = {"X": "${{ github['token'] }}"}
        mutations["bracket github token in ordinary job"] = bracket_token_ordinary

        def expr_continue(spec):
            spec["jobs"]["unit-test"]["steps"][0]["continue-on-error"] = "${{ github.event_name == 'push' }}"
        mutations["expression continue-on-error"] = expr_continue

        def echo_check_release(spec):
            step = next(x for x in spec["jobs"]["release"]["steps"]
                        if "scripts/check-release.sh" in str(x.get("run", "")))
            step["run"] = "echo scripts/check-release.sh"
        mutations["echo check-release"] = echo_check_release

        def assignment_echo_check_release(spec):
            step = next(x for x in spec["jobs"]["release"]["steps"]
                        if "scripts/check-release.sh" in str(x.get("run", "")))
            old_lines = ('TAG="$TAG" VERSION_NAME="$VERSION_NAME" VERSION_CODE="$VERSION_CODE" \\\n'
                         '  PREVIOUS_VERSION_CODE="$PREVIOUS_VERSION_CODE" ALLOW_INITIAL_RELEASE="$ALLOW_INITIAL_RELEASE" ./scripts/check-release.sh')
            new_line = ('PREVIOUS_VERSION_CODE="$PREVIOUS_VERSION_CODE" '
                        'TAG="$TAG" VERSION_NAME="$VERSION_NAME" VERSION_CODE="$VERSION_CODE" '
                        'ALLOW_INITIAL_RELEASE="$ALLOW_INITIAL_RELEASE" echo ./scripts/check-release.sh')
            self.assertIn(old_lines, str(step["run"]))
            step["run"] = str(step["run"]).replace(old_lines, new_line)
        mutations["assignment-prefixed echo check-release"] = assignment_echo_check_release

        def echo_apksigner(spec):
            step = next(x for x in spec["jobs"]["release"]["steps"]
                        if "校验 Release 签名与 versionCode" in str(x.get("name", "")))
            step["run"] = "echo apksigner verify --print-certs $APK && echo aapt2 dump badging"
        mutations["echo signature verification"] = echo_apksigner

        def echo_should_deploy(spec):
            step = next(x for x in spec["jobs"]["deploy-site"]["steps"]
                        if "should-deploy.sh" in str(x.get("run", "")))
            step["run"] = "echo ./scripts/site/should-deploy.sh"
        mutations["echo netlify gate"] = echo_should_deploy

        def cleanup_false(spec):
            step = next(x for x in spec["jobs"]["release"]["steps"]
                        if "清理临时凭据" in str(x.get("name", "")))
            step["if"] = "always() && false"
        mutations["cleanup always&&false"] = cleanup_false

        def hidden_artifact(spec):
            spec["jobs"]["release"]["steps"].append({
                "name": "hidden upload", "if": "false", "uses": "actions/upload-artifact@v4",
                "with": {"name": "renamed", "path": "dist/out.bin", "retention-days": "90"},
            })
        mutations["hidden raw artifact"] = hidden_artifact

        def hidden_cache(spec):
            spec["jobs"]["release"]["steps"].append({"name": "hidden cache", "uses": "actions/cache@v4",
                                                     "with": {"path": "~/.gradle", "key": "k"}})
        mutations["hidden cache action"] = hidden_cache

        def case_deformed_artifact(spec):
            spec["jobs"]["release"]["steps"].append({
                "name": "case hidden upload", "if": "false",
                "uses": "Actions/Upload-Artifact@v4",
                "with": {"name": "renamed", "path": "dist/out.bin", "retention-days": "1"},
            })
        mutations["case-deformed upload-artifact action"] = case_deformed_artifact

        def cache_save_subpath(spec):
            spec["jobs"]["release"]["steps"].append({
                "name": "cache save subpath", "if": "false",
                "uses": "actions/cache/save@v4",
                "with": {"path": "~/.gradle/caches", "key": "k"},
            })
        mutations["cache save subpath action"] = cache_save_subpath

        def hidden_java_cache(spec):
            step = next(x for x in spec["jobs"]["release"]["steps"]
                        if str(x.get("uses", "")).startswith("actions/setup-java@"))
            step["with"]["cache"] = "gradle"
        mutations["hidden gradle cache"] = hidden_java_cache

        def extra_pr_targets(spec):
            spec["on"]["pull_request"]["branches"] = ["main", "dev"]
        mutations["extra PR targets"] = extra_pr_targets

        def omit_document_pr(spec):
            spec["on"]["pull_request"]["paths-ignore"] = ["docs/**", "**.md", "site/**"]
        mutations["omit documentation PRs"] = omit_document_pr

        def restrict_to_app_paths(spec):
            spec["on"]["pull_request"]["paths"] = ["app/**"]
        mutations["limit L1 to app"] = restrict_to_app_paths

        def extra_push_targets(spec):
            spec["on"]["push"]["branches"] = ["main", "release"]
        mutations["extra push targets"] = extra_push_targets

        def forced_update_allowed(spec):
            spec["jobs"]["release"]["if"] = str(spec["jobs"]["release"]["if"]).replace(
                "github.event.forced == false && ", "")
        mutations["forced update allowed"] = forced_update_allowed

        def manual_tag_dispatch_allowed(spec):
            spec["jobs"]["release"]["if"] = str(spec["jobs"]["release"]["if"]).replace(
                "github.event_name == 'push'", "github.event_name != 'schedule'")
        mutations["manual tag dispatch allowed"] = manual_tag_dispatch_allowed

        def always_release(spec):
            spec["jobs"]["release"]["if"] = "always() && " + str(spec["jobs"]["release"]["if"])
        mutations["always on release"] = always_release

        def skip_existing_check(spec):
            step = next(x for x in spec["jobs"]["release"]["steps"]
                        if "发版前置校验" in str(x.get("name", "")))
            step["run"] = "echo absent"
        mutations["skip existing release lookup"] = skip_existing_check

        def attach_echo(spec):
            step = next(x for x in spec["jobs"]["release"]["steps"]
                        if "附加到 GitHub Release" in str(x.get("name", "")))
            step["run"] = "echo gh release create --verify-tag update.json"
        mutations["echo release attach"] = attach_echo

        def remove_verify_tag(spec):
            step = next(x for x in spec["jobs"]["release"]["steps"]
                        if "附加到 GitHub Release" in str(x.get("name", "")))
            step["run"] = str(step["run"]).replace("--verify-tag ", "")
        mutations["remove --verify-tag"] = remove_verify_tag

        def remove_cleanup_always(spec):
            step = next(x for x in spec["jobs"]["release"]["steps"]
                        if "清理临时凭据" in str(x.get("name", "")))
            step["if"] = "success()"
        mutations["cleanup success only"] = remove_cleanup_always

        def deploy_mask(spec):
            step = next(x for x in spec["jobs"]["deploy-site"]["steps"]
                        if "should-deploy.sh" in str(x.get("run", "")))
            step["run"] = str(step["run"]).replace("./scripts/site/should-deploy.sh",
                                                    "./scripts/site/should-deploy.sh || true")
        mutations["deploy || true"] = deploy_mask

        def manual_not_main(spec):
            spec["jobs"]["deploy-site"]["if"] = str(spec["jobs"]["deploy-site"]["if"]).replace(
                "github.ref == 'refs/heads/main'", "true")
        mutations["manual deploy not main"] = manual_not_main

        def deploy_bypass_success(spec):
            spec["jobs"]["deploy-site"]["if"] = str(spec["jobs"]["deploy-site"]["if"]).replace(
                "needs.release.result == 'success'", "true")
        mutations["deploy always bypass success"] = deploy_bypass_success

        def remove_netlify_needs(spec):
            spec["jobs"]["deploy-site"].pop("needs", None)
        mutations["missing Netlify needs"] = remove_netlify_needs

        def wrong_pages_input(spec):
            spec["jobs"]["pages-deploy"]["if"] = str(spec["jobs"]["pages-deploy"]["if"]).replace(
                "inputs.deploy_pages == true", "inputs.deploy_netlify == true")
        mutations["wrong pages input"] = wrong_pages_input

        def checkout_persist(spec):
            step = next(x for x in spec["jobs"]["release"]["steps"]
                        if str(x.get("uses", "")).startswith("actions/checkout@"))
            step["with"].pop("persist-credentials", None)
        mutations["checkout persistence"] = checkout_persist

        def reintroduce_test_apk(spec):
            spec["jobs"]["test-apk"] = {"runs-on": "ubuntu-latest", "steps": []}
        mutations["reintroduce test-apk"] = reintroduce_test_apk

        def remove_latest_lookup(spec):
            step = next(x for x in spec["jobs"]["release"]["steps"]
                        if "发版前置校验" in str(x.get("name", "")))
            step["run"] = str(step["run"]).replace(
                "python3 -B scripts/release-lookup.py latest-release",
                "gh api repos/$GITHUB_REPOSITORY/releases/latest || true")
        mutations["fail-open latest-release lookup"] = remove_latest_lookup

        def remove_draft_atomic(spec):
            step = next(x for x in spec["jobs"]["release"]["steps"]
                        if "附加到 GitHub Release" in str(x.get("name", "")))
            step["run"] = str(step["run"]).replace("--draft ", "")
        mutations["non-atomic public release create"] = remove_draft_atomic

        def remove_target_sha(spec):
            step = next(x for x in spec["jobs"]["release"]["steps"]
                        if "附加到 GitHub Release" in str(x.get("name", "")))
            step["run"] = str(step["run"]).replace('--target "$GITHUB_SHA"', "")
        mutations["missing --target SHA on release create"] = remove_target_sha

        def remove_atomic_publish(spec):
            step = next(x for x in spec["jobs"]["release"]["steps"]
                        if "附加到 GitHub Release" in str(x.get("name", "")))
            step["run"] = str(step["run"]).replace("--draft=false", "--draft=true")
        mutations["missing atomic --draft=false publish"] = remove_atomic_publish

        def reintroduce_zero_fallback(spec):
            step = next(x for x in spec["jobs"]["release"]["steps"]
                        if "附加到 GitHub Release" in str(x.get("name", "")))
            step["run"] = str(step["run"]) + "\nVERSION_CODE=${VERSION_CODE:-0}\n"
        mutations["reintroduce versionCode:-0 fallback"] = reintroduce_zero_fallback

        def remove_cert_pin(spec):
            step = next(x for x in spec["jobs"]["release"]["steps"]
                        if "校验 Release 签名与 versionCode" in str(x.get("name", "")))
            step["run"] = str(step["run"]).replace(
                "8557d314271ee37733ea69000fd7136ec5e4470d1985e02ad454f05678ae9e75", "0" * 64)
        mutations["remove official cert pin"] = remove_cert_pin

        def remove_apk_sha_recheck(spec):
            step = next(x for x in spec["jobs"]["release"]["steps"]
                        if "附加到 GitHub Release" in str(x.get("name", "")))
            step["run"] = str(step["run"]).replace('"$SHA256" != "$VERIFIED_APK_SHA256"', "false")
        mutations["remove verified APK SHA256 check"] = remove_apk_sha_recheck

        def remove_release_serial_concurrency(spec):
            spec["jobs"]["release"].pop("concurrency", None)
        mutations["remove release serial concurrency"] = remove_release_serial_concurrency

        def cancel_release_concurrency(spec):
            spec["jobs"]["release"]["concurrency"]["cancel-in-progress"] = "true"
        mutations["cancel-in-progress on release concurrency"] = cancel_release_concurrency

        def remove_update_json_cleanup(spec):
            step = next(x for x in spec["jobs"]["release"]["steps"]
                        if "清理临时凭据" in str(x.get("name", "")))
            step["run"] = str(step["run"]).replace(" update.json ", " ")
        mutations["omit update.json from cleanup"] = remove_update_json_cleanup

        self.assertEqual(52, len(mutations))
        for name, mutate in mutations.items():
            spec = load()
            mutate(spec)
            with self.subTest(name=name):
                self.assertNotEqual([], check_ci(spec), name)


if __name__ == "__main__":
    unittest.main()

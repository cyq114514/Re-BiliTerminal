"""Run the unchanged git diff --check gate; disclose locations, never source lines."""
import os
import re
import subprocess
import sys

SHA = re.compile(r"[0-9a-f]{40}\Z")
# Show only these source roots/types and names already present in the *base* tree.
SAFE = re.compile(rb"(?:app/src/(?:main|test|androidTest)/(?:java|res)/|scripts/|\.github/workflows/)"
                  rb"(?:[A-Za-z0-9_][A-Za-z0-9_.-]*/)*[A-Za-z0-9_][A-Za-z0-9_.-]*"
                  rb"\.(?:java|kt|xml|py|sh|json|ya?ml)\Z")
HEADER = re.compile(rb"(.{1,4096}):([1-9][0-9]{0,8}): .{1,256}\Z")
LIMIT, MAX_FILES, MAX_LINES = 131072, 16, 8


def summary(data, truncated, trusted):
    # Git may echo a complete added source line after an error. No excerpt/reason,
    # even a line which resembles a diagnostic or Actions command, leaves this parser.
    lines = data.split(b"\n")
    rows, hidden, count = {}, 0, 0
    for i, header in enumerate(lines[:-1]):
        if header.startswith(b"+"):
            continue
        m = HEADER.fullmatch(header)
        if not m:
            continue
        name, number = m.groups()
        count += 1
        if len(name) > 240 or name not in trusted or not SAFE.fullmatch(name):
            hidden += 1
            continue
        row = rows.setdefault(name, [0, 0, []])
        row[0] += 1
        # Match only a complete echoed addition directly following its header.
        if i + 1 < len(lines) - 1 and lines[i+1].startswith(b"+") and lines[i+1].endswith(b"\r"):
            row[1] += 1
        if len(row[2]) < MAX_LINES:
            row[2].append(number.decode("ascii"))
    out = [f"Diagnostic locations: {count}; withheld: {hidden}; "
           f"visible file groups omitted: {max(0, len(rows)-MAX_FILES)}; "
           f"capture: {'partial' if truncated else 'complete'}."]
    for name, (total, crlf, sample) in sorted(rows.items())[:MAX_FILES]:
        out.append(f"{name.decode('ascii')} | diagnostics={total} | CRLF-added={crlf} | lines={','.join(sample)}")
    return "\n".join(out)


def run(base, merge):
    if not all(SHA.fullmatch(s) for s in (base, merge)):
        print("Invalid candidate IDs; no whitespace verdict.")
        return 1
    env = dict(os.environ, LC_ALL="C", GIT_TERMINAL_PROMPT="0")
    # No configuration changes to core.whitespace; preserve Git's exact return code.
    with subprocess.Popen(["git", "diff", "--check", "--no-color", "--no-ext-diff",
                           base, merge, "--"], stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, env=env) as proc:
        prefix = proc.stdout.read(LIMIT + 1)
        while proc.stdout.read(65536):
            pass
        rc = proc.wait()
    if rc == 0:
        return 0
    if rc == 2:
        trusted = subprocess.run(["git", "ls-tree", "-r", "--name-only", "-z", base], env=env,
                                 stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
        paths = set(trusted.stdout.split(b"\0")) if trusted.returncode == 0 else set()
        print(summary(prefix[:LIMIT], len(prefix) > LIMIT, paths))
    else:
        print(f"git diff --check failed (exit {rc}); no whitespace verdict.")
    return rc if rc > 0 else 1


if __name__ == "__main__":
    raise SystemExit(run(os.environ.get("BASE_SHA", ""), os.environ.get("GITHUB_SHA", "")))

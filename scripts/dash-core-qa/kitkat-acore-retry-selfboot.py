#!/usr/bin/env python3
"""Retry once a self-booting KitKat acceptance script on the exact acore marker.

Scripts such as legacy-resources/device.sh own their AVD lifecycle.  They run
the shared guard after boot, together with an outer retry that reruns them on
a fresh AVD only when that exact marker is present.
"""

from __future__ import annotations

import argparse
import os
from pathlib import Path
import shutil
import subprocess
import sys
import time

sys.path.insert(0, str(Path(__file__).resolve().parent))
import kitkat_acore as acore


def _remove_ci_path(path):
    resolved = Path(path).expanduser()
    if not resolved.is_absolute():
        raise RuntimeError("--clean must be an absolute CI path: %r" % path)
    if resolved == Path(resolved.anchor) or resolved == Path.home():
        raise RuntimeError("refusing to clean %s" % resolved)
    if resolved.is_dir():
        shutil.rmtree(resolved)
    elif resolved.exists():
        resolved.unlink()


def retry_selfboot(
    command,
    env,
    evidence_dir,
    label,
    *,
    archive_root="kitkat-acore-evidence",
    clean_paths=(),
    wait_before_retry=2,
    run=subprocess.call,
    sleep=time.sleep,
    move=shutil.move,
):
    evidence = Path(evidence_dir)
    code = run(command, env=env)
    if code == 0:
        return 0
    if not acore.marker_is_acore(evidence / "kitkat-os-failed.txt"):
        return code

    archive = Path(archive_root) / "kitkat-acore-retry" / (
        label + "-attempt1"
    )
    if archive.exists():
        print(
            "[kitkat-acore-retry-selfboot] %s: attempt-1 already archived; "
            "refusing another retry" % label,
            flush=True,
        )
        return code
    archive.parent.mkdir(parents=True, exist_ok=True)
    if evidence.exists():
        move(str(evidence), str(archive))
    for path in clean_paths:
        _remove_ci_path(path)
    print(
        "[kitkat-acore-retry-selfboot] %s: exact OS_INFRA_FAILURE archived at %s; "
        "rerunning once on a fresh guest" % (label, archive),
        flush=True,
    )
    sleep(wait_before_retry)
    return run(command, env=env)


def main(argv=None):
    parser = argparse.ArgumentParser()
    parser.add_argument("--evidence-dir", required=True)
    parser.add_argument("--label", required=True)
    parser.add_argument("--clean", action="append", default=[])
    parser.add_argument(
        "--archive-root",
        default=os.environ.get(
            "KITKAT_RETRY_EVIDENCE_DIR", "kitkat-acore-evidence"
        ),
    )
    parser.add_argument("command", nargs=argparse.REMAINDER)
    args = parser.parse_args(argv)
    command = list(args.command)
    if command and command[0] == "--":
        command = command[1:]
    if not command:
        parser.error("a command is required after --")
    return retry_selfboot(
        command,
        dict(os.environ),
        args.evidence_dir,
        args.label,
        archive_root=args.archive_root,
        clean_paths=args.clean,
    )


if __name__ == "__main__":
    sys.exit(main())

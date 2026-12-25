#!/usr/bin/env python3
"""Check one API19 guest for the exact acore boot crash and write the marker."""

import argparse
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import kitkat_acore


def main(argv=None):
    parser = argparse.ArgumentParser()
    parser.add_argument("evidence_dir")
    args = parser.parse_args(argv)
    return kitkat_acore.guard(Path(args.evidence_dir))


if __name__ == "__main__":
    sys.exit(main())

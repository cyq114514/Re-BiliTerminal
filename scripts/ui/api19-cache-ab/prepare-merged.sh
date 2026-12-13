#!/usr/bin/env bash
set -euo pipefail
[[ "$#" == 6 ]] || { echo "usage: prepare-merged.sh <checkout> <pinned-main> <landed92> <landed93> <landed94> <new-build-dir>"; exit 2; }
repo="$1"; fixed="$2"; m92="$3"; m93="$4"; m94="$5"; out="$6"
legacy=ba77eb54444fb091867f97407bf2d82975184a04
for sha in "$fixed" "$m92" "$m93" "$m94"; do
  [[ "$sha" =~ ^[0-9a-f]{40}$ ]] || { echo "Use exact commit SHAs"; exit 2; }
done
[[ "$m92" != "$m93" && "$m92" != "$m94" && "$m93" != "$m94" ]] || { echo "Require 3 distinct landed SHAs"; exit 2; }
[[ "$(git -C "$repo" rev-parse refs/tags/v1.5.2^{commit})" == "$legacy" ]] || { echo "Unexpected release tag"; exit 2; }
[[ "$(git -C "$repo" rev-parse refs/remotes/origin/main^{commit})" == "$fixed" ]] || { echo "Expected local origin/main does not match pinned fixed SHA"; exit 2; }
for sha in "$legacy" "$m92" "$m93" "$m94"; do
  git -C "$repo" merge-base --is-ancestor "$sha" "$fixed" || { echo "Expected ancestor not on fixed main: $sha"; exit 2; }
done
echo "Verified fixed main contains the released baseline and all 3 supplied landed commits"
[[ "${AB_GATE_ONLY:-0}" != 1 ]] || exit 0
here="$(cd "$(dirname "$0")" && pwd)"
exec bash "$here/prepare.sh" "$repo" "$fixed" "$out"

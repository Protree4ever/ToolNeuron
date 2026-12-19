#!/usr/bin/env bash
# Vendors the Atomic Engine at an exact commit into the :atomic-shim module.
# Usage: scripts/fetch-atomic-engine.sh <commit-sha>
#        ATOMIC_ENGINE_SHA=<sha> scripts/fetch-atomic-engine.sh
set -euo pipefail

REPO="${ATOMIC_ENGINE_REPO:-https://github.com/AtomicBot-ai/atomic-llama-cpp-turboquant.git}"
SHA="${1:-${ATOMIC_ENGINE_SHA:-}}"
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DEST="$ROOT/atomic-shim/src/main/cpp/atomic-engine-src"

if [ -z "$SHA" ]; then
    echo "usage: $0 <commit-sha>  (or set ATOMIC_ENGINE_SHA)" >&2
    exit 2
fi

rm -rf "$DEST"
git init -q "$DEST"
git -C "$DEST" remote add origin "$REPO"
git -C "$DEST" fetch -q --depth 1 origin "$SHA"
git -C "$DEST" checkout -q FETCH_HEAD

echo "Atomic Engine pinned at $(git -C "$DEST" rev-parse HEAD)"

#!/usr/bin/env bash
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
# No paths of this computer in the binary.
RUSTFLAGS="--remap-path-prefix=$HOME=." cargo build --release --manifest-path "$HERE/native/Cargo.toml"
python3 "$HERE/nodes/make-nodes.py"
"$HERE/nodes/build.sh" "$@"
python3 "$HERE/nodes/dist.py"

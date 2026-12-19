#!/usr/bin/env bash
# AOT compile cvlab.<name> (src/ or test/) to target/<name>.
set -euo pipefail
cd "$(dirname "$0")"
name=${1:?usage: ./build.sh <name>   e.g. main, spike-test}
OPT=${OPT:-2}
source scripts/env.sh
if [[ -d target/_cache && -n $(find src native "$qt_src" -name '*.hpp' -newer target/_cache | head -1) ]]; then
  rm -rf target/_cache
fi
# ClojureNative leaves a large link object and compile dirs in TMPDIR; keep
# them out of a tmpfs /tmp.
export TMPDIR=$PWD/target/tmp
rm -rf "$TMPDIR"; mkdir -p "$TMPDIR"
trap 'rm -rf "$TMPDIR"' EXIT
# One module cache per target: loading cljn_qt/resource.o from a cache
# written by another target's build fails in the JIT linker (Delta32
# relocation to __dso_handle out of range), reproducibly. See
# docs/upstream-issues/2026-12-19-aot-object-dso-handle-out-of-range.
"$JANK" -O"$OPT" "${jank_flags[@]}" --module-path "$module_path" \
  --build-dir "target/_cache/$name" compile "cvlab.$name" --name "$name"
echo "built target/$name"

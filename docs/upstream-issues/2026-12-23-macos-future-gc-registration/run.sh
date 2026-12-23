#!/usr/bin/env bash
# Aborts on Apple Silicon without the fix. Env: JANK (default: jank).
cd "$(dirname "$0")"
"${JANK:-jank}" --module-path . run-main repro 2>&1
echo "exit status: $?"

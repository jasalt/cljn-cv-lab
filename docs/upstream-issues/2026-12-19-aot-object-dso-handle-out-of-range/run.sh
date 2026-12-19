#!/usr/bin/env bash
# 1. AOT-compile lib.core into the module cache (build/).
# 2. control: lib/core.o loads from the cache. Works.
# 3. app: the same, after crowd fills the address space near __dso_handle. Fails.
# 4. app with no cached lib/core.o (lib.core JIT-compiled from source). Works.
# Env: JANK (default: jank).
cd "$(dirname "$0")"
JANK=${JANK:-jank}
s() { echo "--- jank ${*:2}"; "$@" 2>&1 | grep -v '^\s*$' | head -4; echo "exit status: ${PIPESTATUS[0]}"; }
rm -rf build
s "$JANK" -I src --module-path src --build-dir build compile-module lib.core
s "$JANK" -I src --module-path src --build-dir build run-main control
s "$JANK" -I src --module-path src --build-dir build run-main app
rm -rf build
s "$JANK" -I src --module-path src --build-dir build run-main app
rm -rf build

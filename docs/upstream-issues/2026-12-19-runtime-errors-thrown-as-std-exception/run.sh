#!/usr/bin/env bash
# Prints which C++ type each runtime error is thrown as. Env: JANK (default: jank).
cd "$(dirname "$0")"
"${JANK:-jank}" --module-path . run-main repro 2>&1 | tee actual.txt
echo "exit status: ${PIPESTATUS[0]}" | tee -a actual.txt

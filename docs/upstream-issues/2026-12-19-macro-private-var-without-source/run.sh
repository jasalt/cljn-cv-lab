#!/usr/bin/env bash
# 1. As a script: eval of a quoted defmethod form fails.
# 2. Over nREPL: defmethod fails without a "file" in the eval message, works with one.
# Env: JANK (default: jank). Needs python3.
cd "$(dirname "$0")"
JANK=${JANK:-jank}

echo "=== jank run-main repro"
"$JANK" --module-path src run-main repro 2>&1 | grep -v '^\s*$' | head -4
echo "exit status: ${PIPESTATUS[0]}"

echo "=== nREPL"
rm -f .nrepl-port server.log
"$JANK" --module-path src run-main repro -- nrepl > server.log 2>&1 &
pid=$!
trap 'kill $pid 2>/dev/null; rm -f .nrepl-port server.log' EXIT
for _ in $(seq 1 240); do [[ -s .nrepl-port ]] && break; sleep 0.5; done
port=$(cat .nrepl-port)
e() { echo "--- $*"; python3 client.py "$port" "$@"; }
e '(defmethod area :tri [{:keys [b h]}] (/ (* b h) 2))'
e '(defmethod area :tri [{:keys [b h]}] (/ (* b h) 2))' src/repro.jank
e '(area {:shape :tri :b 4 :h 3})'
e '(defmacro splice [& body] `(do ~@body))'
e '(defmacro splice [& body] `(do ~@body))' src/repro.jank

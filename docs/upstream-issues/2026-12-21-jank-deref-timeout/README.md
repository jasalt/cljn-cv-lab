# `(deref promise timeout-ms timeout-val)` returns nil

Found while writing `test/cvlab/scrub_test.jank` (2026-12-21).

```clojure
(let [p (promise)]
  (future (sleep-ms 50) (deliver p :late))
  [(deref p 5 :timeout)        ; before delivery
   (deref p 2000 :timeout)     ; after the 50 ms delivery
   @p])
;; observed: [nil nil :late]
;; Clojure:  [:timeout :late :late]
```

Both timed derefs gave `nil`: not the timeout value, and not the delivered
value when it arrives within the timeout. The plain `@p` works.

Still the case on upstream `1341afc` (2026-12-23), in JIT mode, and for `future`
deref with a timeout too.

First seen with the jank build in this repo's flake (`git+file:../clojurenative`,
branch `llm-macos-fixes`), AOT-compiled test binary on macOS arm64.

Workaround here: poll an atom with `cv/sleep-ms` (see `wait-for` in
`test/cvlab/scrub_test.jank`).

# Over nREPL, `defmethod` fails: "`clojure.core/defmethod*` is private"

Status: found 2026-12-18 in cljn-cv-lab (bead `cljn-cv-lab-60u`); not reported yet.
Upstream: [clojurenative/clojurenative issues](https://github.com/clojurenative/clojurenative/issues).

Duplicate check, 2026-12-19 (GitHub issue search, open and closed, in
clojurenative/clojurenative): searched `private var`, `private-var eval`,
`is private and can only be accessed`, `defmethod`, `multimethod repl`,
`nrepl private`, `macro expansion private`, `concat*`, `NO_SOURCE_PATH`. No match.
Related, closed: [#1145](https://github.com/clojurenative/clojurenative/issues/1145)
(Detect private var access, which added the check),
[#317](https://github.com/clojurenative/clojurenative/issues/317) (private
`clojure.core` vars referred into all namespaces).

Overlapping drafts (the issue text below links them too):

- **Same bug:** `jankyard/docs/upstream-issues/2026-12-02-jank-nrepl-syntax-quote-splice`
  (a `defmacro` with `` `(... ~@x) `` fails over nREPL: "`clojure.core/concat*`
  is private"). It has the same cause with a different private var. **File
  this issue only, not that one.** This issue finds the cause, and its repro
  and title cover both. After filing, mark that draft as sent with this
  issue's number in `jankyard/docs/upstream-issues/jank-issues.md`.
- **Fix interaction:** `jankyard/docs/upstream-issues/2026-12-02-jank-aot-var-metadata-size`
  proposes stripping more `:jank/source` metadata. Applied to forms that are
  later analyzed, that would make more forms fail this check (see "Related"
  below). If both are filed, replace
  `#<aot-var-metadata-size>` below with its number, and add this issue's
  number to that one.

Local context: in cljn-cv-lab, live-editing a pipeline step with `defmethod`
over nREPL failed. The workaround is to call the private var directly,
`(#'clojure.core/defmethod* multifn dispatch-val f)` (see
`cvlab.pipeline/set-step!`).

Everything needed is in this directory. Run `./run.sh`, with `JANK=…` if
`jank` isn't on `PATH`. It needs `python3` for `client.py`. The output is
in `actual.txt`.

---

## Issue draft

**Title:** Macros that expand to private `clojure.core` vars fail over nREPL and in `eval` of constructed forms (`defmethod`, `` ` ``+`~@`)

## Description

Some `clojure.core` macros expand to calls to private vars: `defmethod`
expands to `clojure.core/defmethod*`, and a syntax-quote with `~@` expands to
`clojure.core/concat*`. The analyzer allows this because the call comes from a
macro expansion (`can_access_var(var, !macro_expansions.empty())` in
`analyze/processor.cpp`).

The analyzer learns about an expansion only from the `:jank/macro-expansion`
metadata on the expanded form. `context::macroexpand` adds that metadata only
when the original form has a known source:

```cpp
// src/cpp/jank/runtime/context.cpp, context::macroexpand
auto const source{ object_source(o) };
if(source != read::source::unknown())
{
  ... meta = runtime::assoc(meta, macro_kw, quoted_o); ...
}
```

`meta_source` returns `unknown()` when `:jank/source` has no `:file`. The
reader leaves out `:file` when `*file*` is `NO_SOURCE_PATH`. So the macro
expansion isn't recorded, `macro_expansions` stays empty, and the private var
check fails, for any form that has no source file:

- **nREPL `eval` without a `"file"` field.** The server binds `*file*` to the
  message's `"file"`, and the default is `"NO_SOURCE_PATH"`. Most clients
  don't send `"file"` when evaluating a snippet or the REPL buffer, so
  `(defmethod ...)` typed at the REPL always fails.
- **`eval` of a quoted or constructed form**, such as
  `(eval '(defmethod ...))` or `(eval (list 'defmethod ...))`.

The same form works in a loaded file, through nREPL when `"file"` is sent,
and through `eval` of `read-string` while a file is loading.

## Reproduction steps

`src/repro.jank`:

```clojure
;; `defmethod` expands to the private `clojure.core/defmethod*`. Macro
;; expansions may use private vars, but the analyzer only treats a form as a
;; macro expansion when the original form has a source file in its metadata.
(ns repro
  (:require [jank.nrepl.server.core :as nrepl]))

(defmulti area :shape)

;; In a loaded file: works.
(defmethod area :square [{:keys [side]}] (* side side))

(defn- try-eval [label form]
  (try (binding [*ns* (the-ns 'repro)] (eval form))
       (println label "ok")
       (catch :default _ (println label "FAILS: clojure.core/defmethod* is private"))))

(defn -main [& args]
  (println "loaded file:" (area {:shape :square :side 3}))
  (if (= (first args) "nrepl")
    (nrepl/-main)
    (do
      ;; A form read while *file* is set has source metadata: works.
      (try-eval "eval of read-string:" (read-string "(defmethod area :rect [{:keys [w h]}] (* w h))"))
      ;; A quoted form: fails.
      (try-eval "eval of quoted form:" '(defmethod area :tri [{:keys [b h]}] (/ (* b h) 2)))
      ;; A constructed form has none: fails.
      (try-eval "eval of constructed form:" (list 'defmethod 'area :circle '[{:keys [r]}] '(* 3 r r))))))
```

Without nREPL:

```sh
jank --module-path src run-main repro
```

Over nREPL: start `jank --module-path src run-main repro -- nrepl` and
evaluate these forms in namespace `repro`. Send each one once without and once
with `"file"` in the eval message. `run.sh` and `client.py` in the attached
directory do this.

```clojure
(defmethod area :tri [{:keys [b h]}] (/ (* b h) 2))
(defmacro splice [& body] `(do ~@body))
```

Actual (`actual.txt`):

```text
=== jank run-main repro
loaded file: 9
eval of read-string: ok
eval of quoted form: FAILS: clojure.core/defmethod* is private
eval of constructed form: FAILS: clojure.core/defmethod* is private
exit status: 0
=== nREPL
--- (defmethod area :tri [{:keys [b h]}] (/ (* b h) 2))
err: error: The var `clojure.core/defmethod*` is private and can only be accessed from namespace `clojure.core`.
--- (defmethod area :tri [{:keys [b h]}] (/ (* b h) 2)) src/repro.jank
value: #object [multi_function 0x7fdcc2e64e80]
--- (area {:shape :tri :b 4 :h 3})
value: 6
--- (defmacro splice [& body] `(do ~@body))
err: error: The var `clojure.core/concat*` is private and can only be accessed from namespace `clojure.core`.
--- (defmacro splice [& body] `(do ~@body)) src/repro.jank
value: #'repro/splice
```

Expected: every case works, as in Clojure. Whether the form has a source
file shouldn't affect whether a macro expansion may use private vars.

Possible fix: in `context::macroexpand`, always record that a form came from
a macro expansion. Only the source location needs to depend on
`object_source(o)`. Another option is to track "inside a macro expansion" in
the analyzer as a flag, separate from the metadata used for error reporting.

## jank health check

Built by Nix from a local checkout of `main` at
[`5756c34b4`](https://github.com/clojurenative/clojurenative/commit/5756c34b441a5349dd72b195f1203588ba2bc859)
(2026-12-17), with clang and LLVM 23.1.0. The only local change is a bdwgc
submodule fork, which is unrelated to this issue.

```text
─ ✅ operating system: linux
─ ✅ default triple: x86_64-unknown-linux-gnu
─ ✅ jank version: jank-0.1-alpha
─ ✅ jank cmake build type: Release
─ ✅ configured clang path: …/clang-wrapper-23.1.0/bin/clang++ (found)
─ ✅ jank runtime initialized
─ ✅ jank can jit compile c++
─ ✅ jank can aot compile working binaries
```

## Machine information

```text
Linux lima-default 6.19.10-300.fc44.x86_64 #1 SMP PREEMPT_DYNAMIC Wed Mar 25 18:23:49 UTC 2026 x86_64 GNU/Linux
```

## Additional context

- The workaround for `defmethod` at the REPL is
  `(#'clojure.core/defmethod* multifn dispatch-val (fn [...] ...))`, or to
  make the client send `"file"`.
- `(macroexpand-1 '(defmethod ...))` over nREPL returns the expected
  `(clojure.core/defmethod* ...)`. Only analysis of the expansion fails.
- `eval` of a quoted form fails even inside a loaded file. Quoted data loses
  `:jank/source` in the optimize pass (`analyze/pass/strip_source_meta.cpp`),
  so it looks like a form with no source too.

## Related

- This issue also covers the `concat*` case: a `defmacro` whose syntax-quote
  uses `~@` (`` `(do ~@body) ``) fails over nREPL with "`clojure.core/concat*`
  is private". It's the last two nREPL evals in the repro. Any macro that
  expands to a private `clojure.core` var is affected.
- #<aot-var-metadata-size> (AOT Var metadata keeps nested `:jank/source`)
  proposes stripping more `:jank/source` metadata. As long as the private-var
  check depends on that metadata, a strip that reaches forms that are later
  macroexpanded (for example a reader option that drops source positions)
  would make every such macro fail. Fixing this issue first, so the check no
  longer depends on source metadata, removes the conflict.
- [#1145](https://github.com/clojurenative/clojurenative/issues/1145) added
  the private var check.

## I acknowledge that
- [ ] I have searched the jank repository (both open and closed Issues) and confirm this is not a duplicate of an existing issue.
- [ ] I have checked the "Preview" tab on all text fields to ensure that everything looks right, and have wrapped all configuration and code in code blocks with a group of three backticks (` ``` `) on separate lines.

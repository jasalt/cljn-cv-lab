# Most runtime errors are thrown as `std::exception`, not `jank::error_ref`

Status: found 2026-12-19 in cljn-cv-lab (bead `cljn-cv-lab-o17`); not reported yet.
Upstream: [clojurenative/clojurenative issues](https://github.com/clojurenative/clojurenative/issues).

Duplicate check, 2026-12-19 (GitHub issue search, open and closed, in
clojurenative/clojurenative): searched `invalid call exception`, `catch error_ref`,
`runtime error type catch`, `invalid_arity`. No match. Related:
[#1029](https://github.com/clojurenative/clojurenative/issues/1029) (open, "Move
`error_ref` into `exception_info`": jank-produced errors should only need an
`object_ref` catch). That issue assumes jank errors are `error_ref`. This draft
documents the other half: most runtime errors are plain `std::exception`, so
fixing #1029 alone would not give one catch clause. Also related: jankyard's
`2026-12-02-jank-catch-default-binds-nil` and kmetia's
`2026-12-14-catch-all-binding-is-nil`; with a working `:default` binding, user
code could avoid the problem by catching everything. Link #1029 when filing.

Local context: cljn-cv-lab's `cvlab.errors/translate` turns runtime errors into
`ex-info`. A version with only `(catch cpp/jank.error_ref e …)` let
`(nil 1)` escape as an uncaught exception in four AOT builds. It looked like a
codegen bug, but the reproduction shows the exception is a
`std::runtime_error` (`invalid_arity`), which that clause correctly doesn't
match. The code generator emits plain C++ `catch(T e)` clauses
(`codegen/cpp_processor.cpp`) and behaves correctly.

Everything needed is in this directory. Run `./run.sh`, with `JANK=…` if
`jank` isn't on `PATH`. Output is in `actual.txt`.

---

## Issue draft

**Title:** Runtime errors are thrown as three unrelated C++ types; most are `std::exception`, which an `object_ref` or `error_ref` catch misses

## Description

Code that must handle any error from jank code needs three typed `catch`
clauses, and there is no documentation of which errors use which type:

| Error | Thrown as |
|---|---|
| `(throw (ex-info …))` | `jank::runtime::object_ref` |
| failed `cpp/cast` trait conversion | `jank::error_ref` |
| `(+ 1 x)` with a string, `(nth [] 3)`, `(assoc 1 2 3)` | `std::runtime_error` |
| calling `nil`, a number, or a keyword with the wrong arity | `jank::invalid_arity<N>` (a `std::runtime_error`) |

At 5756c34b4, `compiler+runtime` has about 255 `throw std::…`/`invalid_arity`
sites and 57 `throw error::…`/`make_error` sites. The book's
[exceptions page](https://book.jank-lang.org/cpp-interop/native-exceptions.html)
says jank values are caught as `object_ref` and C++ library exceptions as their
C++ types. It doesn't say that jank's own runtime errors are C++ exceptions too.

On the JVM, all of these are `Throwable` and one `(catch Exception e …)`
handles them. In jank, `(catch cpp/jank.runtime.object_ref e …)` (the form
used by `clojure.core`, for example in `load-lib`) misses all but the first
row. `(catch :default e …)` catches all of them but binds `e` to nil, so the
message is lost.

## Reproduction steps

`repro.jank`:

```clojure
(ns repro
  (:include "jank/error.hpp" "exception"))

(defn- kind [f]
  (try (f) :no-error
       (catch cpp/jank.runtime.object_ref _ :object_ref)
       (catch cpp/jank.error_ref _ :error_ref)
       (catch cpp/std.exception _ :std.exception)))

(defn- message [f]
  (try (f) nil
       (catch cpp/jank.runtime.object_ref e (ex-message e))
       (catch cpp/jank.error_ref e (str (.-message (cpp/* e))))
       (catch cpp/std.exception e (str (cpp/.what e)))))

(defn -main [& _]
  (let [missing (identity nil)
        cases [["ex-info" #(throw (ex-info "thrown" {}))]
               ["(+ 1 \"x\")" #(+ 1 "x")]
               ["(+ 1 x)" #(+ 1 (identity "x"))]
               ["cpp/cast" #(cpp/abs (cpp/cast cpp/int (identity "x")))]
               ["(assoc 1 2 3)" #(assoc 1 2 3)]
               ["(nth [] 3)" #(nth [] 3)]
               ["(nil 1)" #(missing 1)]
               ["(:k 1 2 3)" #(:k 1 2 3)]
               ["(5)" #((identity 5))]]]
    (doseq [[label f] cases]
      (println label "->" (kind f) "--" (message f)))))
```

```
$ jank --module-path . run-main repro
ex-info -> :object_ref -- thrown
(+ 1 "x") -> :std.exception -- Can't add a int to const char *.
(+ 1 x) -> :std.exception -- not a number: "x"
cpp/cast -> :error_ref -- Objects of type 'persistent_string' do not support the 'number_like' behavior.
(assoc 1 2 3) -> :std.exception -- Objects of type `small_integer` are not associatively writable.
(nth [] 3) -> :std.exception -- The index `3` is out of bounds for this `persistent_vector`.
(nil 1) -> :std.exception -- Invalid call to `nil` with `1` args provided.
(:k 1 2 3) -> :std.exception -- Invalid call to `keyword` with `3` args provided.
(5) -> :std.exception -- Invalid call to `small_integer` with `0` args provided.
```

Expected: every runtime error can be caught, with its message, by one clause,
as with `Exception` on the JVM.

## Suggestion

- Throw runtime errors as one jank type that an `object_ref` catch sees, for
  example `ex-info` with `:jank/error-kind`. #1029 proposes this for
  `error_ref`; including `invalid_arity` and the `std::runtime_error` sites
  would give a single catch clause.
- Until then, document the three types on the exceptions page, or let
  `(catch :default e …)` bind a value (converting `std::exception` and
  `error_ref` to `ex-info`).

## Environment

ClojureNative 5756c34b441a5349dd72b195f1203588ba2bc859 (Nix flake build,
x86_64-linux, clang 23). Same result in `run-main` and an AOT build
(`jank compile`, -O2).

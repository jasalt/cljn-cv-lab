# Upstream issue drafts (ClojureNative)

The Sent column shows which have been filed. To send one, open an issue at
[clojurenative/clojurenative](https://github.com/clojurenative/clojurenative/issues/new)
with the title and the text under "Issue draft" in its README, and attach its
directory as the reproduction (`./run.sh`, output in `actual.txt`).

| Draft | Title | Overlaps | Sent |
|---|---|---|---|
| [`2026-12-19-macro-private-var-without-source`](2026-12-19-macro-private-var-without-source/) | Macros that expand to private `clojure.core` vars fail over nREPL and in `eval` of constructed forms | Supersedes jankyard `2026-12-02-jank-nrepl-syntax-quote-splice` (same bug, `concat*`): don't file that one. Fix interaction with jankyard `2026-12-02-jank-aot-var-metadata-size`. | not yet |
| [`2026-12-19-aot-object-dso-handle-out-of-range`](2026-12-19-aot-object-dso-handle-out-of-range/) | Loading an AOT module `.o` into the JIT fails when `__dso_handle` is more than 2 GiB away | Same code path as jankyard `2026-12-02-jank-module-cache-freshness`. File both. | not yet |
| [`2026-12-19-runtime-errors-thrown-as-std-exception`](2026-12-19-runtime-errors-thrown-as-std-exception/) | Runtime errors are thrown as three unrelated C++ types; most are `std::exception` | Extends #1029 (`error_ref` into `exception_info`); related to jankyard `catch-default-binds-nil`. | not yet |
| [`2026-12-23-macos-future-gc-registration`](2026-12-23-macos-future-gc-registration/) | Futures abort with "Collecting from unknown thread" in macOS Nix builds | Worked around with a compiler flag in `flake.nix`. | [#1276](https://github.com/clojurenative/clojurenative/issues/1276), open |

Rechecked on 2026-12-23 against upstream `1341afc` (macOS arm64):

| Issue | Result | Workaround |
|---|---|---|
| `-l` with a path fails to link on macOS | fixed upstream (#1279) | our patch dropped |
| LLVM doesn't build on aarch64-darwin | fixed upstream (#1274) | our nixpkgs bump dropped |
| Futures and the GC on macOS ([#1276](https://github.com/clojurenative/clojurenative/issues/1276)) | still crashes | our patch replaced by a compiler flag in `flake.nix` |
| Private vars in macros over nREPL | still fails | `set-step!` kept |
| Runtime errors as `std::exception` | unchanged | `cvlab.errors` kept |
| Timed `deref` returns nil (promises and futures) | still fails | polling kept |
| `__dso_handle` out of range | not settled: the repro is Linux-only | one build dir per target kept |

jankyard's drafts are in `../../../jankyard/docs/upstream-issues/` (index:
`jank-issues.md`). Linked drafts contain `#<draft-name>` placeholders. After
filing one, replace the placeholder in its partner with the real issue
number, and fill in the Sent column in both indexes.

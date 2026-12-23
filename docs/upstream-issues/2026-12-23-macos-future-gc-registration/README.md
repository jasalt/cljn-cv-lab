# Futures abort with "Collecting from unknown thread" on Apple Silicon

Status: reproduced 2026-12-23 on upstream `1341afc`; not reported yet, and not
checked for duplicates. Run `./run.sh`; output is in `actual.txt`.

`repro.jank` starts futures that allocate while the main thread does too. On
macOS arm64 the process aborts (exit 134) in 3 of 3 JIT runs and 3 of 3 AOT runs.

`runtime::future` in `compiler+runtime/src/cpp/jank/runtime/core.cpp` registers
its thread with the GC on every platform except macOS, on the assumption that
BDWGC does it there. Registering on macOS as well, and unregistering only if that
registration succeeded, fixes it: 3 of 3 JIT and 3 of 3 AOT runs pass.

The fix is `nix/jank-macos-future-gc.patch` in this repo, from
jasalt/clojurenative `8b6e30961`. The flake applies it on macOS only.

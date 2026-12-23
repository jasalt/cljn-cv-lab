# Futures abort with "Collecting from unknown thread" in macOS Nix builds

Status: reported as [#1276](https://github.com/clojurenative/clojurenative/issues/1276), open.
Reproduced again 2026-12-23 on upstream `1341afc`. Run `./run.sh`; output is in `actual.txt`.

`repro.jank` starts futures that allocate while the main thread does too. On
macOS arm64, with the Nix-built compiler, the process aborts (exit 134) in 3 of 3 JIT runs and 3 of 3 AOT runs.

`runtime::future` in `compiler+runtime/src/cpp/jank/runtime/core.cpp` registers
its thread with the GC on every platform except macOS, on the assumption that
BDWGC does it there. According to the analysis in #1276, that holds for the
Homebrew build only because of C++ header order; the Nix build uses Apple's libc++
headers, and its future threads stay unregistered. Registering on macOS as well, and unregistering only if that
registration succeeded, fixes it: 3 of 3 JIT and 3 of 3 AOT runs pass.

That source fix is jasalt/clojurenative `8b6e30961` ("patch" below).

## Workaround used here

`flake.nix` builds unmodified upstream with `-D_LIBCPP_REMOVE_TRANSITIVE_INCLUDES`
on macOS, as suggested in #1276. The flag makes libc++ headers include less, so
the GC's header is read before the thread header and its `pthread_create`
replacement, which registers the thread, takes effect.

Tested 2026-12-23 on `1341afc`, macOS arm64, Nix. The stress test ran 8 futures
at a time, with nested futures and forced collections. REPL runs had stdin
closed and a 12 s limit.

| Build | `future` creates threads with | Stress, JIT | Stress, AOT | REPL starts |
|---|---|---|---|---|
| upstream | `pthread_create` | 0 of 5 | 0 of 10 | 4 of 8 |
| patch | `pthread_create`, then registers | 5 of 5 | 10 of 10 | 8 of 8 |
| flag | `GC_pthread_create` | 5 of 5 | 10 of 10 | 8 of 8 |
| both | `GC_pthread_create` | 5 of 5 | 10 of 10 | 8 of 8 |

This project's 24 core and Qt tests also pass with the flag-only compiler.

The flag's limits: it depends on header order, so an upstream include change could
undo it unnoticed, and the Nix wrapper passes it on to all C++ that jank compiles.
After `nix flake update jank`, run `nix develop -c ./run.sh` in this directory; it
should print `gc futures ok`. If it aborts, the flag has stopped working.

For upstream, explicit registration (the patch) is sturdier. "Both" covers the
double-registration worry: BDWGC has already registered the thread,
`GC_register_my_thread` returns `GC_DUPLICATE`, and the patch then leaves
unregistering to BDWGC.

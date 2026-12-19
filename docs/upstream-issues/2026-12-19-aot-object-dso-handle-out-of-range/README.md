# Loading a cached module `.o` fails: "relocation to `__dso_handle` is out of range of Delta32 fixup"

Status: found 2026-12-18 in cljn-cv-lab (bead `cljn-cv-lab-i58`); not reported yet.
Upstream: [clojurenative/clojurenative issues](https://github.com/clojurenative/clojurenative/issues).

Duplicate check, 2026-12-19 (GitHub issue search, open and closed, in
clojurenative/clojurenative): searched `__dso_handle`, `Delta32`,
`out of range`, `fixup`, `relocation out of range`, `JIT session error`,
`Failed to find symbol jank_load`, `global ctors object`, `cached object
file`, `module cache`, `compile-module JIT`. No match. Possibly related:
[#866](https://github.com/clojurenative/clojurenative/issues/866)
(AOT "illegal text-relocations" on Intel macOS, also about the code model and
relocations of AOT objects),
[#1209](https://github.com/clojurenative/clojurenative/issues/1209)
("Failed to materialize symbols" that depends on what was loaded before).
Related draft: `jankyard/docs/upstream-issues/2026-12-02-jank-module-cache-freshness`
(the cache is reused after an included header changes). It's a different
bug in the same code path (`loader::find` / `load_o`), so file both. The
issue text below links it. Replace `#<module-cache-freshness>` with its
number when filing, and add this issue's number to that one.

Local context: in cljn-cv-lab, `jank compile` of two programs with one shared
`--build-dir` failed on the second program, 4 of 4 times. The first build
had cached `cljn_qt/resource.o` (it includes Qt headers). The second build
loaded that `.o` after it had JIT-compiled a lot of Qt code:

```text
JIT session error: In graph …/cljn_qt/resource.o, section .text.startup: relocation target
0x7fe91e2fdffc (__dso_handle:0x7fe91e2fe000 + 0xfffffffffffffffc) is out of range of Delta32 fixup at add…
error: Failed to find symbol: 'jank_load_cljn_qt_resource'
```

The workaround is one `--build-dir` per program, so no program loads a
`.o` that another program cached.

Everything needed is in this directory. Run `./run.sh`, with `JANK=…` if
`jank` isn't on `PATH`. The output is in `actual.txt`. The result was the
same in 3 of 3 runs.

---

## Issue draft

**Title:** Loading an AOT module `.o` into the JIT fails when `__dso_handle` is more than 2 GiB away (Delta32 fixup out of range)

## Description

A namespace that includes a header with a namespace-scope object that has a
non-trivial destructor, for example `inline std::string`, gets an AOT module
object whose static initializer (`.text.startup`) registers the destructor
with `__cxa_atexit(dtor, &obj, &__dso_handle)`. Clang compiles the module
`.o` with the default small code model, so that reference is a 32-bit
PC-relative relocation (`R_X86_64_PC32 __dso_handle - 4`).

When the JIT later loads the `.o` (`processor::load_object`, from the module
cache), JITLink puts the object's sections wherever its memory manager
allocates. `__dso_handle` is the JIT's own definition, allocated early. If
the new allocation is more than ±2 GiB from it, the fixup doesn't fit. The
object fails to link, and loading the module fails with
`Failed to find symbol: 'jank_load_<module>'`.

So whether a cached module loads depends on how much the process has
JIT-compiled before. A large working set, such as Qt headers and many
modules, is enough. The same module JIT-compiled from source works, because
the JIT compiles IR with `CodeModel::Large`.

The repro reserves the free address space near `__dso_handle` with
`PROT_NONE` mappings instead of compiling a lot of code, so it fails every
time.

## Reproduction steps

`src/lib/state.hpp`:

```cpp
#pragma once
#include <string>

// A namespace-scope object with a non-trivial destructor. Its dynamic
// initializer registers the destructor with __cxa_atexit(..., &__dso_handle).
namespace demo
{
  inline std::string greeting{ "hello" };
}
```

`src/lib/core.jank`:

```clojure
(ns lib.core
  (:include "lib/state.hpp"))

(defn greeting [] (cpp/.size cpp/demo.greeting))
```

`src/control.jank`:

```clojure
(ns control
  (:require [lib.core :as lib]))

(defn -main [& _]
  (println "greeting size:" (lib/greeting)))
```

`src/app.jank`, the same as `control` but it loads `crowd` first:

```clojure
(ns app
  (:require [crowd]
            [lib.core :as lib]))

(defn -main [& _]
  (println "greeting size:" (lib/greeting)))
```

`src/crowd.jank`. It stands in for a large JIT working set:

```clojure
(ns crowd
  "Fills the free address space within 3 GiB of __dso_handle with PROT_NONE
   reservations, so the JIT's next allocation lands more than 2 GiB from it.
   It stands in for a large JIT working set (Qt headers, many modules)."
  (:include "cstdio" "cstdint" "sys/mman.h"))

(cpp/raw "extern \"C\" void *__dso_handle;
namespace crowd {
inline long long fill() {
  auto const dso = reinterpret_cast<std::uintptr_t>(&__dso_handle);
  auto const lo = dso - (3ull << 30), hi = dso + (3ull << 30);
  long long filled = 0;
  std::uintptr_t prev_end = 0;
  auto *maps = std::fopen(\"/proc/self/maps\", \"r\");
  char line[512];
  while(std::fgets(line, sizeof line, maps)) {
    unsigned long long start, end;
    if(std::sscanf(line, \"%llx-%llx\", &start, &end) != 2) continue;
    auto const gap_start = prev_end > lo ? prev_end : lo;
    auto const gap_end = start < hi ? start : hi;
    if(prev_end && gap_start < gap_end
       && mmap(reinterpret_cast<void *>(gap_start), gap_end - gap_start, PROT_NONE,
               MAP_PRIVATE | MAP_ANONYMOUS | MAP_NORESERVE | MAP_FIXED_NOREPLACE, -1, 0)
            != MAP_FAILED)
      filled += gap_end - gap_start;
    prev_end = end;
  }
  std::fclose(maps);
  std::printf(\"__dso_handle at %p, reserved %lld MiB around it\\n\", (void *)dso, filled >> 20);
  std::fflush(stdout);
  return filled;
} }")

(def filled (cpp/crowd.fill))
```

```sh
jank -I src --module-path src --build-dir build compile-module lib.core
jank -I src --module-path src --build-dir build run-main control  # works
jank -I src --module-path src --build-dir build run-main app      # fails
rm -rf build
jank -I src --module-path src --build-dir build run-main app      # works: lib.core from source
```

Actual (`actual.txt`):

```text
--- jank -I src --module-path src --build-dir build compile-module lib.core
exit status: 0
--- jank -I src --module-path src --build-dir build run-main control
greeting size: 5
exit status: 0
--- jank -I src --module-path src --build-dir build run-main app
__dso_handle at 0x7fd5fa951000, reserved 5157 MiB around it
JIT session error: In graph build/x86_64-unknown-linux-gnu-…/lib/core.o, section .text.startup: relocation target 0x7fd5fa950ffc (__dso_handle:0x7fd5fa951000 + 0xfffffffffffffffc) is out of range of Delta32 fixup at address 0x7fd5fa951000 (<anonymous block> @ 0x7fd53a8ae000 + 0x33)
─ runtime/uncaught-exception ───────────────────────────────────────────────────
error: Failed to find symbol: 'jank_load_lib_core'
exit status: 1
--- jank -I src --module-path src --build-dir build run-main app
__dso_handle at 0x7f23d766f000, reserved 5157 MiB around it
greeting size: 5
exit status: 0
```

Expected: `app` prints `greeting size: 5` with the cached `lib/core.o`, as it
does without the cache.

The relocation in the cached object:

```text
$ readelf -rW build/*/lib/core.o | grep __dso_handle
0000000000000033  0000009e00000002 R_X86_64_PC32  0000000000000000 __dso_handle - 4
```

Possible fixes:

- Compile module objects meant for JIT loading with `-mcmodel=large`, to
  match the JIT's own `CodeModel::Large`. That also covers other PC32
  references from such objects to JIT-defined symbols.
- Or give each loaded object a nearby `__dso_handle`, or reserve one
  contiguous region for the JIT's allocations (a slab memory manager), so
  32-bit fixups between JIT allocations always fit.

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

- Seen in practice with `jank compile` of two programs sharing a
  `--build-dir`: the second compile loads the first one's cached
  `cljn_qt/resource.o`, which has three such initializers (a
  `std::unordered_map`, a `std::exception_ptr`, …), after JIT-compiling a lot
  of Qt code.
- The final AOT executable isn't affected. The system linker places
  `__dso_handle` normally there.

## Related

- #<module-cache-freshness>: the module cache is reused after a header the
  module `:include`s changes. Same code path (a cached `.o` chosen in
  `loader::find` and loaded with `load_o`). Both bugs make loading a cached
  object less reliable than compiling from source. Together they push users
  toward wiping or splitting `target/_cache` by hand.
- [#866](https://github.com/clojurenative/clojurenative/issues/866): AOT
  objects and the code model / relocations on Intel macOS.

## I acknowledge that
- [ ] I have searched the jank repository (both open and closed Issues) and confirm this is not a duplicate of an existing issue.
- [ ] I have checked the "Preview" tab on all text fields to ensure that everything looks right, and have wrapped all configuration and code in code blocks with a group of three backticks (` ``` `) on separate lines.

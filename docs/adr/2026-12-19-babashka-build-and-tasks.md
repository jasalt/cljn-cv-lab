# ADR: Babashka for all build, run and check scripts

- Date: 2026-12-19
- Status: Implemented
- Parent: [gui-shells-and-shared-core](2026-12-19-gui-shells-and-shared-core.md)

## Context

Today's bash scripts and what they do:

- `scripts/env.sh`: flags, module path, and rebuilds `libcvlab.so` when it
  is stale;
- `build.sh`: AOT, with a per-target cache, cache invalidation on header
  changes, and a `TMPDIR` under `target/`;
- `run`: rebuild if stale, then run with `LD_LIBRARY_PATH`;
- `dev`: JIT `run-main`;
- `run-tests`: build-only first, then run with a timeout and require a
  success line, because binaries can exit 0 after an uncaught exception;
- `run-bench`;
- `scripts/fetch-fixtures.sh`.

Two shells mean three flavours (`core`, `qt`, `imgui`), two more native
library sets, an ImGui dependency build, and overlay tooling. Bash would
grow flavour-switching conditionals and string-split flag handling. Babashka
gives data-driven targets and real path handling, and jank-imgui and commons
already use bb.

## Decision

### Layout

```
bb.edn                    ; :paths ["bb"], :min-bb-version, tasks delegate to namespaces
bb/cvlab/env.clj          ; Nix shell check, pkg-config, flavours -> jank flags + module path
bb/cvlab/native.clj       ; libcvlab.so, libcvlab_qt.so (staleness, clang++)
bb/cvlab/imgui_deps.clj   ; fetch + build ImGui into target/deps (pinned)
bb/cvlab/jank.clj         ; build (AOT), run, dev (JIT run-main)
bb/cvlab/tests.clj        ; test registry runner
bb/cvlab/checks.clj       ; check:boundary
bb/cvlab/overlay.clj      ; overlay:check / :branch / :status (overlay ADR)
bb/cvlab/fixtures.clj     ; fetch test photo
bb/targets.edn            ; every buildable target: ns, flavour, test success line
```

### Environment: plain Nix flake (supersedes the original devenv setup)

Use a single `pkgs.mkShell` for `x86_64-linux`. Pin ClojureNative with
submodules in `flake.nix`, follow `jank/nixpkgs` for all packages, and
commit `flake.lock`. This keeps the compiler, native libraries and Mesa on
one glibc without maintaining a second nixpkgs pin. The flake provides bb
and the environment; bb owns all tasks. We use no devenv services or task
features that justify a separate CLI. Run `nix develop -c bb test` or
enter `nix develop` and run `bb test` directly.

### Targets (`bb/targets.edn`)

The binary name is the target key, the same as today's
`compile <ns> --name <name>`.

```clojure
{;; apps
 "qt.main"       {:ns cvlab.qt.main       :flavour :qt}
 "imgui.main"    {:ns cvlab.imgui.main    :flavour :imgui}
 "bench"         {:ns cvlab.bench         :flavour :qt}
 ;; tests: :success is a regex the output must match
 "engine-test"     {:ns cvlab.engine-test     :flavour :core :success "^engine frames, errors, sources, snapshot and leaks passed$"}
 "scene-test"      {:ns cvlab.scene-test      :flavour :core :success "^scene format, fit and validation passed$"}
 "view-model-test" {:ns cvlab.view-model-test :flavour :core :success "^view model passed$"}
 "pipeline-test"   {:ns cvlab.pipeline-test   :flavour :core :success "^pipeline data, defmulti and release discipline passed$"}
 "qt.spike-test"   {:ns cvlab.qt.spike-test   :flavour :qt :success "^spike opencv ops, sources and errors passed$"}
 "qt.panel-test"   {:ns cvlab.qt.panel-test   :flavour :qt :success "^panel controls and pipeline atom stay in sync$"}
 "qt.window-test"  {:ns cvlab.qt.window-test  :flavour :qt :success "^window frames, live process, sources and errors passed$"}
 "qt.canvas-test"  {:ns cvlab.qt.canvas-test  :flavour :qt :success "^canvas draws Mat frames with overlays from data$"}
 "qt.detect-test"  {:ns cvlab.qt.detect-test  :flavour :qt :success "^face detection step, overlays and errors passed$"}
 "imgui.panel-test"  {:ns cvlab.imgui.panel-test  :flavour :imgui :success "^imgui panel and pipeline atom stay in sync$"}
 "imgui.canvas-test" {:ns cvlab.imgui.canvas-test :flavour :imgui :success "^imgui canvas draws scenes on the draw list$"}
 "imgui.window-test" {:ns cvlab.imgui.window-test :flavour :imgui :success "^imgui root pulls frames from the engine$"}
 "overlay-test"      {:ns imgui-overlay.overlay-test :flavour :imgui-overlay :success "^jank-imgui overlay passed$"}}
```

During step 0 (before the restructure), the file lists today's targets:
`main` and `bench` as `:qt`, and the six tests under their current names and
namespaces, all `:qt`. Each later step edits this file. Targets are data, so
the bb code doesn't change.

### Flavours (`bb/cvlab/env.clj`)

A flavour is a map built from pkg-config and paths:
`{:module-path [...] :flags [...] :native-libs [...]}`.

| Flavour | module path | jank flags (beyond common) | native prerequisites |
|---|---|---|---|
| `:core` | `src test` | opencv `-I`, `-L`, `-lopencv_core`, `-lcvlab` | `libcvlab.so` |
| `:qt` | `src test bench $CLJN_QT_SRC` | `-D QT_NO_KEYWORDS`, Qt6Widgets cflags/libs, `-I $CLJN_QT_SRC`, `-lcvlab_qt` | `libcvlab.so`, `libcvlab_qt.so` |
| `:imgui` | `src test ext/jank-imgui/src ext/jank-imgui/test $JANK_IMGUI_SRC` | `-I target/deps/imgui/include` (+ `backends`, `misc/cpp`), `-L target/deps/imgui/lib -lcvlab_imgui`, glfw3 + gl pkg-config | `libcvlab.so`, ImGui deps |
| `:imgui-overlay` | `ext/jank-imgui/src ext/jank-imgui/test ext/jank-imgui/examples $JANK_IMGUI_SRC` | ImGui flags only (**no** opencv, no cvlab) | ImGui deps |

Common to all flavours: `-I src -I native -L target`.

Flag splitting copies `scripts/env.sh`. `-I`, `-D` and `-L` become two
arguments, and `-l` stays one. Write it as one function with a unit test in
`bb/cvlab/env_test.clj`, run by `bb test:bb`.

Environment overrides: `JANK` (default `jank`), `CLJN_QT_SRC` (default
`../cljn-qt/src`), `JANK_IMGUI_SRC` (default `../jank-imgui/src`), `OPT`
(default 2).

The guard stays: fail with today's message unless `JQT_NIX_ENV` is set. It
is set by `flake.nix`.

### Native libraries (`bb/cvlab/native.clj`)

The same compiler command as `scripts/env.sh`: `${CXX:-clang++} -std=c++20
-O2 -fPIC -shared -Wall -I native`.

- `target/libcvlab.so` is built from `native/cvlab/cvlab.cpp` and
  `mat_handle`-free sources, using opencv4 cflags and
  `-lopencv_core -lopencv_imgproc -lopencv_videoio -lopencv_objdetect -lopencv_imgcodecs`.
  It has no Qt.
- `target/libcvlab_qt.so` is built from `native/cvlab/qt_bridge.cpp`, using
  Qt6Gui and opencv4 cflags and `-L target -lcvlab`, plus Qt6Gui libs. Only
  `:qt` builds it.

A library is stale when any input `.cpp` or `.hpp` it depends on is newer
than it. Use `fs/modified-since`. Before step 1, only `libcvlab.so` exists,
with today's Qt flags.

### ImGui dependencies (`bb/cvlab/imgui_deps.clj`, `bb imgui:deps`)

The commons `-sys` packages are CMake projects that lein-jank drives, and
the `imgui-sys/lib/imgui` submodule is not checked out in `../commons`. We
don't depend on lein. Instead:

1. Fetch ocornut/imgui at the commit commons pins (`d15966ff6cb48adacaae2f6d40230b4194d8ea70`,
   see `git -C ../commons ls-tree HEAD imgui-sys/lib/imgui`) into
   `target/deps/imgui/src`, with `git init` + `fetch --depth 1 <sha>` +
   `checkout`. If `../commons/imgui-sys/lib/imgui` is checked out at that
   commit, copy it instead (this also works offline).
2. Build **one shared library** `target/deps/imgui/lib/libcvlab_imgui.so`
   from:
   - `imgui.cpp`, `imgui_draw.cpp`, `imgui_tables.cpp`, `imgui_widgets.cpp`,
     `imgui_demo.cpp`;
   - `misc/cpp/imgui_stdlib.cpp`;
   - `backends/imgui_impl_glfw.cpp`, `backends/imgui_impl_opengl2.cpp`;

   with `pkg-config --cflags --libs glfw3 gl`.

   It has to be shared because the JIT loads `-l` libraries as shared
   objects. That's also why it isn't the commons static `.a` archives. Name
   it `cvlab_imgui` so it can't clash with a system libimgui.
3. Copy the headers to `target/deps/imgui/include`, keeping the `backends/`
   and `misc/cpp/` subdirectories. Upstream jank-imgui includes `"imgui.h"`,
   `"misc/cpp/imgui_stdlib.h"`, `"imgui_impl_glfw.h"` and
   `"imgui_impl_opengl2.h"`, so add `-I include` and `-I include/backends`.
4. Also build implot, at the commit pinned in
   `git -C ../commons ls-tree HEAD implot-sys/lib/implot`. `imgui.plot` is
   only loaded if required, so this step is optional. Skip it unless the
   shell uses plots.
5. Write `target/deps/imgui/stamp.edn`
   `{:imgui <sha> :compiler … :flags …}`. Rebuild when it differs.

Shell packages: `pkgs.glfw`, `pkgs.libGL`, `pkgs.babashka`, `pkgs.git`.
Verify that pkg-config names `glfw3` and `gl` resolve inside `nix develop`.

Step 4 is done when `bb build:example e01` builds and runs
`../jank-imgui/examples/e01_hello.jank`. Implement that as a target with
`:module-path-extra ["$JANK_IMGUI_SRC/../examples"]` (`e01-hello` ns) and
flavour `:imgui-overlay`. It is a manual GUI check, not part of `bb test`.

### Build, run, dev (`bb/cvlab/jank.clj`)

The same semantics as today:

- **`bb build <target>`**:
  1. ensure the flavour's native prerequisites exist;
  2. invalidate `target/_cache/<target>` if any `.hpp` under `src`, `native`,
     `ext` or the flavour's library sources is newer than it;
  3. set `TMPDIR=target/tmp/<target>`, created fresh and removed afterwards,
     per target so parallel builds don't clash;
  4. run
     `$JANK -O$OPT <flags> --module-path <mp> --build-dir target/_cache/<target> compile <ns> --name <target>`,
     which writes `target/<target>`.

  Keep the build-dir comment that references
  `docs/upstream-issues/2026-12-19-aot-object-dso-handle-out-of-range`.
- **`bb run <target> [args…]`**:
  - rebuild if the binary is missing or anything under `src`, `native`,
    `test`, `bench`, `ext` or `bb/targets.edn` is newer than it;
  - then exec the binary with `LD_LIBRARY_PATH=target:target/deps/imgui/lib:$LD_LIBRARY_PATH`;
  - `--build-only` stops after the build.
- **`bb dev <shell> [args…]`**, where shell is `qt` or `imgui`: runs
  `$JANK <flags> --module-path <mp> run-main cvlab.<shell>.dev-main args…`.
  During step 0 it's `bb dev`, which runs `cvlab.dev-main`.
- **`bb bench [frames]`** is `bb run bench`.

Use `babashka.process/exec` for run and dev, so signals and exit codes pass
straight through. Use `process/shell` for builds.

### Tests (`bb/cvlab/tests.clj`)

- `bb test [flavour-or-target…]`:
  - with no args, runs `check:boundary` (once it exists), `overlay:check`
    (once it exists) and then every target that has `:success`, in
    `targets.edn` order: `core` first, then `qt`, `imgui`, `imgui-overlay`;
  - arguments filter by flavour keyword name (`core`, `qt`, `imgui`,
    `overlay`) or by exact target name.
- Per target:
  - fetch fixtures once;
  - `bb run <t> --build-only`; on failure print the output and stop;
  - run with `QT_QPA_PLATFORM=offscreen` (default, overridable) and a
    timeout of `CVLAB_TEST_TIMEOUT` (default 300) s, using `process` with
    `:timeout` handling;
  - fail on a timeout, a non-zero exit, or output that doesn't match
    `:success`;
  - print the output.

  These are the same rules as `run-tests`.
- `bb test:bb` runs the bb unit tests (`bb/cvlab/*_test.clj`, with
  `clojure.test`).

### Boundary check (`bb check:boundary`)

The forbidden patterns, applied to the files that make up the core:
- `src/cvlab/*.jank` (not subdirectories);
- `native/cvlab/cvlab.{hpp,cpp}`;
- `native/cvlab/mat_handle.hpp`;
- `test/cvlab/*.jank` (not subdirectories).

Patterns:
- requires of `cljn-qt.` or `imgui.`;
- includes of `cljn_qt/`, `Q[A-Z]` headers, `imgui`, `GLFW/` or `GL/`;
- the identifiers `QImage`, `QString` and `jqt`.

Also check that `ext/jank-imgui/**` doesn't mention `cvlab` or `opencv`. This
duplicates `overlay:check` rule 5 on purpose, so `bb test` catches it even
without the overlay tasks.

Report `file:line: pattern` and exit 1. Parse with regexes over lines. The
core files are small, so a real reader isn't needed.

### Fixtures

`bb fixtures` ports `scripts/fetch-fixtures.sh` with `babashka.http-client`
or `curl`. It checks the JPEG magic bytes `FF D8 FF` instead of `file`, and
staying offline is fine.

### Task names (`bb tasks` output)

```
build  run  dev  bench  test  test:bb  fixtures  clean
native  imgui:deps  check:boundary
overlay:check  overlay:test  overlay:status  overlay:branch
```

`bb clean` removes `target/` except `target/deps` and `target/fixtures`.
`bb clean --all` removes everything.

### Removal

When `bb test` reproduces today's results (step 0), delete `build.sh`, `run`,
`dev`, `run-tests`, `run-bench`, `scripts/env.sh` and
`scripts/fetch-fixtures.sh`. Update the README "Running" section in the same commit.

## Consequences

- One entry point (`bb`) and a data file for targets. Adding a test means one
  line in `targets.edn`.
- Contributors need bb, which `nix develop` provides.
- The ImGui build doesn't need lein, cmake or the lein-jank middleware. We
  replicate what the commons `jank-build.bb` files compute: include dirs,
  link dirs and libraries.

## Validation

- Step 0: `nix develop -c bb test` passes the same six tests as
  `./run-tests` did, and the timing is about the same (record both in
  Implementation notes). `bb run main` and `bb dev` behave like the old
  scripts, and `bb bench 100` prints the table.
- `bb test:bb` is green (flag splitting, staleness, target filtering).
- After step 6: `bb test` runs everything. `bb test core` works with
  `CLJN_QT_SRC=/nonexistent`, which proves the core is independent of Qt.

## Implementation notes

Step 0: all six tests passed via both `./run-tests` (5m58s) and
`devenv shell -- bb test` (3m24s). Different targets needed rebuilding,
so these are not comparable clean-build timings. Warm `bb test qt`: 14.7s.
`bb test:bb` passed, `bb bench 100` reported zero leaks, and offscreen
`bb run main` and `bb dev` stayed up until stopped (dev wrote `.nrepl-port`).
The runner uses GNU `timeout` as before, after building the binary. An
interrupted AOT build reproduced the documented Delta32 error; removing
only the affected target's cache allowed a fresh build.

Steps 2–3: `bb test core` excludes Qt flags, libraries and module paths.
`bb check:boundary` checks core files and overlay source code, not prose
in overlay documentation. It also runs before filtered tests. A temporary
`cljn-qt.core` require failed both entry points at the expected file and line.

Step 4: commons pins Dear ImGui `1.92.9 WIP` (`IMGUI_VERSION_NUM 19284`).
`bb imgui:deps` fetches the commit from a matching local commons checkout
or GitHub and symlinks `include` to its private checkout to keep headers in
sync. `pkg-config` resolves `glfw3` and `gl`. The GLVND loader also needs a
compatible driver: ImGui runs add the pinned Mesa library path. Without it,
GLFW failed to find GLX framebuffer configs on Xvfb. Verified the visible
`eo1-hello` window with `xdotool` on Xvfb. No ImPlot dependency is needed.

### Flake-pinned sources (2026-12-19)

cljn-qt (`8318b2c`), jank-imgui (`424e641`) and Dear ImGui (`d15966f`) are
`flake = false` inputs in `flake.nix`, so a single checkout runs on Linux
with Nix and no sibling repositories. This supersedes the sibling defaults
above (`../cljn-qt/src`, `../jank-imgui/src`) and the Dear ImGui fetch from
`../commons` or GitHub:

- The dev shell's `shellHook` sets `CLJN_QT_SRC` and `JANK_IMGUI_SRC` to the
  store paths unless they are already set, and `CVLAB_IMGUI_SRC` to the
  Dear ImGui source. The bb tasks no longer have fallbacks; outside the shell
  they fail with a message to run `nix develop`.
- `bb imgui:deps` links `target/deps/imgui/src` to `CVLAB_IMGUI_SRC` and
  builds from there. Its stamp records the store path, so changing the pin
  rebuilds the library.
- cljn-qt `8318b2c` is the last commit whose flake doesn't pin a custom
  ClojureNative branch (`9eaa1b8` follows `llm-macos-fixes`). Only its
  `src` is used; its flake is not evaluated.

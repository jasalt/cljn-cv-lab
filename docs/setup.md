# Setup and running

On Linux (x86-64) and macOS (Apple Silicon), use Nix with `nix-command` and
`flakes` enabled. The flake pins the compiler, Dear ImGui and cljn-datastar from GitHub and
expects sibling checkouts of the two GUI bindings:

| Input | Source | Revision |
|---|---|---|
| `jank` | clojurenative/clojurenative, `main` (with submodules) | `1341afc` |
| `cljn-qt` | ../cljn-qt | `e325a63` |
| `jank-imgui` | ../jank-imgui | `424e641` |
| `imgui` | ocornut/imgui (Dear ImGui) | `d15966f` |
| `cljn-datastar` | [jasalt/cljn-datastar](https://github.com/jasalt/cljn-datastar) (web server and Datastar SDK) | `b98aaf5` |

Clone them side by side:

```sh
git clone https://github.com/jasalt/cljn-qt.git
git clone https://github.com/kylc/jank-imgui.git
git clone https://github.com/jasalt/cljn-cv-lab.git
cd cljn-cv-lab
```

The first `nix develop` also builds the compiler if it isn't in your Nix store.
The compiler source is unmodified upstream. On macOS the flake builds it with
`-D_LIBCPP_REMOVE_TRANSITIVE_INCLUDES`: without that flag, background threads
crash with `Collecting from unknown thread`
([#1276](https://github.com/clojurenative/clojurenative/issues/1276),
[notes](upstream-issues/2026-12-23-macos-future-gc-registration/README.md)).

To move to a newer compiler, update the pin, then check on macOS that the flag
still works (it should print `gc futures ok`) and run the tests:

```sh
nix flake update jank
nix develop -c docs/upstream-issues/2026-12-23-macos-future-gc-registration/run.sh
nix develop -c bb test
```

macOS status: the `core` and `qt` suites pass offscreen (aarch64-darwin,
OpenCV 4.13, Qt 6.12), including the AOT `qt.main` binary. The `imgui`
flavour needs a `gl` pkg-config entry, which macOS does not provide
(OpenGL comes as a framework); it remains Linux-only for now.

Inside the [nono](https://nono.sh) sandbox on macOS, `bb` needs
`security.ipc_mode: "full"` (allows POSIX semaphores for GraalVM native-image
binaries). Drawing a Qt window on the display also needs the unsafe seatbelt
rule `(allow iokit-open (iokit-user-client-class "IOSurfaceRootUserClient"))`,
or startup fails with a `qt.qpa.backingstore.iosurface: Failed to lock
QIOSurfaceGraphicsBuffer ... -536870206` error; GPU access is optional. See
[the cljn-qt profile](https://github.com/jasalt/cljn-qt#running-under-nono-on-macos)
for the profile and launch command.

`nix develop` provides Babashka and the compiler, and sets `CLJN_QT_SRC`,
`JANK_IMGUI_SRC`, `CLJN_DATASTAR_SRC` and `CVLAB_IMGUI_SRC` to the pinned sources in the Nix store.
The shell follows ClojureNative's nixpkgs revision for Qt, OpenCV and Mesa.

If the build reports `CvlabCanvas could not be resolved` or that
`CLJN_DATASTAR_SRC does not point at a checkout`, the shell is older
than the pinned cljn-qt: leave it and run `nix develop` again. If it persists,
`unset CLJN_QT_SRC` first.

## Tasks

Run `bb` tasks inside the shell, or use `nix develop -c` for one command:

```sh
nix develop -c bb dev qt             # Qt: JIT + nREPL (.nrepl-port), test pattern
nix develop -c bb dev imgui          # ImGui: the same, shell on the main thread
nix develop -c bb dev qt --camera 0  # or --file clip.avi (loops); same for imgui
nix develop -c bb dev qt --youtube 'https://www.youtube.com/watch?v=dfVK7ld38Ys'
nix develop -c bb run qt.main        # AOT binary target/qt.main (no nREPL)
nix develop -c bb run imgui.main     # AOT binary target/imgui.main
nix develop -c bb release             # macOS standalone .app + zip in release/
nix develop -c bb test               # all tests (or core / qt / web / imgui / names); no ImGui on macOS
nix develop -c bb check:boundary     # toolkit isolation; runs first in bb test
nix develop -c bb test:bb            # build tooling tests
nix develop -c bb overlay:test       # jank-imgui overlay checks and tests
nix develop -c bb bench 100          # AOT benchmark
```

If startup on KDE Plasma fails with `union.general: Requested style "breeze" from plugin "css" but the plugin could not be found!`, try run with built-in QT style `nix develop -c env QT_STYLE_OVERRIDE=Fusion bb run qt.main`.

Set `CVLAB_JOBS=2` (or another positive integer) to build test targets in
parallel. The default is one compiler job to limit memory use; tests run
sequentially regardless of the build limit.

To use a local checkout of cljn-qt, jank-imgui or cljn-datastar, set
`CLJN_QT_SRC`, `JANK_IMGUI_SRC` or `CLJN_DATASTAR_SRC` to its `src` directory before `nix develop`; the shell keeps
values that are already set. To work on the compiler locally, use a checkout
with initialized submodules:

```sh
nix develop --override-input jank 'git+file:../clojurenative?submodules=1' --no-write-lock-file
```

This leaves `flake.lock` unchanged. Run `bb clean` when switching compilers to
avoid reusing old AOT binaries.

## NixOS workaround: ImGui fails to get an EGL display

On NixOS with Wayland and Mesa, if `bb run imgui.main` reports
`EGL: Failed to get EGL display: Success` and segfaults, try the flake's
Mesa driver for this launch only:

```bash
nix develop -c bash -c '
  export __EGL_VENDOR_LIBRARY_FILENAMES="$CVLAB_MESA_LIB/../share/glvnd/egl_vendor.d/50_mesa.json"
  bb run imgui.main
'
```

GLVND normally reads the host's EGL vendor manifest under
`/run/opengl-driver/share/glvnd/egl_vendor.d/`. Its absolute driver path
bypasses `LD_LIBRARY_PATH`. On the affected machine, host Mesa 26.2.4's
`libgallium` required `GLIBC_2.43`, but the application had loaded `libm.so.6`
from glibc 2.42. Selecting the flake's Mesa 26.2.2 manifest avoids that
mismatch. To check for this failure, run `nix develop -c env LD_DEBUG=versions bb run imgui.main 2>&1 | grep 'version lookup error'`.

The pinned `jank-imgui` backend continues after window creation fails,
leading to the swap-interval error and crash. The separate `GLFW library is
not initialized` warning can still appear on a successful launch: the engine
can post a wake-up before GLFW starts.

## ImGui dependency and upstream example

jank-imgui and Dear ImGui come from the flake inputs. `bb imgui:deps` builds
Dear ImGui and its GLFW/OpenGL2 backends into `target/deps/imgui`.

```sh
nix develop -c bb imgui:deps         # build pinned Dear ImGui + GLFW/OpenGL2 backends
nix develop -c bb build:example e01  # AOT compile upstream's e01_hello.jank
nix develop -c bb run e01            # launch the example, building if stale
```

`bb clean` keeps the dependency build. Launching requires a display with
OpenGL support.

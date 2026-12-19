# cljn-cv-lab

An OpenCV desktop demo in ClojureNative (jank) with
[cljn-qt](https://github.com/jasalt/cljn-qt). See [plan.md](plan.md).

Status: plan steps 0–6 (all done; the camera path is untested, see Notes). A window shows the test pattern, a camera or a video
file. A worker thread (`cvlab.engine` future) grabs each frame and runs it
through the pipeline; the GUI thread only shows the newest frame, so a slow
pipeline lowers the frame rate without freezing the window. The pipeline is an
atom of step maps, shown in a side panel (sliders, toggles, add/remove) that is
a view of that atom. The Snapshot button saves the frame on screen as a PNG in
`snapshots/`.

![window](docs/img/window.png)

(Offscreen render from `qt.panel-test`: test pattern through gray → blur → canny,
with the pipeline panel on the right.)

## Layout

```
                  ../cljn-qt  cljn-cv-lab/
                               ├─ native/cvlab/cvlab.{hpp,cpp}  # OpenCV -> target/libcvlab.so
                               ├─ native/cvlab/qt_bridge.cpp    # Qt -> target/libcvlab_qt.so
                               ├─ src/cvlab/vision.jank         # sources + ops on Mat handles, ex-info errors
                               ├─ src/cvlab/pipeline.jank       # pipeline atom, defmulti steps, run-pipeline
                               ├─ src/cvlab/engine.jank         # frame worker, latest result, snapshots
                               ├─ src/cvlab/view_model.jank     # status, controls and scene data
                               ├─ src/cvlab/qt/                 # retained window, panel and canvas
                               ├─ native/cvlab/mat_handle.hpp   # convert<cv::Mat> resource handle
                               ├─ bench/cvlab/bench.jank        # bb bench: Mat vs QImage handles
                               ├─ test/cvlab/*_test.jank        # offscreen, no camera needed
                               └─ bb.edn                        # tasks; bb/cvlab/ holds build logic
```

Only `opencv2/core.hpp` (for `cv::Mat`) is visible to ClojureNative; imgproc
and videoio stay inside `libcvlab.so`, so the JIT parses little OpenCV
(plan §5).

## Running

On x86-64 Linux, use Nix with `nix-command` and `flakes` enabled. For the Qt
app and tests, check out [cljn-qt](https://github.com/jasalt/cljn-qt) at
`../cljn-qt` or set `CLJN_QT_SRC` to its `src` directory.

`nix develop` provides Babashka and the compiler pinned in `flake.nix` and
`flake.lock`, including its submodules. No compiler checkout is required.
The shell follows ClojureNative's nixpkgs revision for Qt, OpenCV and Mesa.
Run `bb` tasks inside the shell, or use `nix develop -c` for one command:

```sh
nix develop -c bb dev qt             # JIT + nREPL (.nrepl-port), test pattern
nix develop -c bb dev qt --camera 0  # or --file clip.avi (loops)
nix develop -c bb run qt.main        # AOT binary target/qt.main (no nREPL)
nix develop -c bb test               # all tests (or bb test core / bb test qt)
nix develop -c bb check:boundary     # toolkit isolation; runs first in bb test
nix develop -c bb test:bb            # build tooling tests
nix develop -c bb bench 100          # AOT benchmark
```

To work on the compiler locally, use a checkout with initialized submodules:

```sh
nix develop --override-input jank 'git+file:../clojurenative?submodules=1' --no-write-lock-file
```

This leaves `flake.lock` unchanged. Run `bb clean` when switching compilers
to avoid reusing old AOT binaries.

### ImGui dependency smoke test

For this example only, check out [jank-imgui](https://github.com/kylc/jank-imgui)
next to this repository (tested at `424e641`), or set `JANK_IMGUI_SRC` to its
`src` directory. No cljn-qt checkout is needed for the example.

```sh
nix develop -c bb imgui:deps         # build pinned Dear ImGui + GLFW/OpenGL2 backends
nix develop -c bb build:example e01  # AOT compile upstream's e01_hello.jank
nix develop -c bb run e01            # launch the example, building if stale
```

The first build fetches Dear ImGui from GitHub unless the pinned commit is
available at `../commons/imgui-sys/lib/imgui`. `bb clean` keeps the dependency
cache. Launching requires a display with OpenGL support.

### From the REPL (`bb dev qt`)

See `examples/repl_demo.jank` for a tour. In short:

```clojure
(in-ns 'cvlab.engine)
(require '[cljn-qt.core :as qt] '[cvlab.pipeline :as p])
(swap! p/pipeline assoc-in [1 :k] 15)  ; the next frame and the panel follow
(p/add-step! :threshold)
(p/set-step! :gray (fn [img _] ...))   ; redefine a step (defmethod doesn't work over nREPL)
(start! {:kind :file :path "target/window-test.avi"})
(qt/gui snapshot!)                     ; => "snapshots/cvlab-20261218-....png"
@state                                 ; {:worker :spec :frames :fps :proc-ms :error}
```

`process` runs on the worker thread (don't touch widgets in it). It gets a
frame handle and returns one. If it returns a new handle,
the loop releases the input. Release any intermediates yourself, as above:
frames are about 1 MB each and the finalizer runs too late at 30 fps.

## Overlays and face detection

![face overlay](docs/img/faces.png)

The view is `cvlab.qt.canvas`, a paint widget with `:image` and `:text` next to
`:polyline` (see `docs/paint-image.md`). One command list draws the frame and
the overlays; `cvlab.scene/fit` maps frame pixels to widget pixels. Pipeline ops
can `annotate`: the `:faces` op runs a Haar cascade (`cvlab.vision/detect-faces`,
inside `libcvlab.so`, on a copy shrunk to 320 px) and returns rects as plain
maps, which the window turns into boxes and labels. It is off by default and is
first in the list, so it looks at the unfiltered frame. Tick it in the panel.
`bb fixtures` downloads `lena.jpg` for `detect-test`; offline,
that part is skipped.

## Mat handles and a benchmark

Frames are `cv::Mat` resource handles (`native/cvlab/mat_handle.hpp`, shaped
like `cljn-qt.resource`'s `QImage` handles). Ops take and return Mats, so
nothing converts between steps. Display uses `cvlab::qt::mat_view` to share
aligned Mat buffers; snapshots use OpenCV directly. `cvlab.qt.image` holds
the copying `QImage` benchmark baseline. `cvlab.vision/live-count` counts
Mat handles separately from Qt resources.

`bb bench` (AOT, 640×480 BGR, gray → blur 5 → canny, this VM, 400 frames):

| | per frame |
|---|---|
| Mat handles, 3 ops | 0.49 ms |
| QImage handles, 3 ops | 0.98 ms |
| one op (gray), Mat / QImage | 0.02 ms / 0.30 ms |
| pattern source alone | 1.56 ms |
| source + 3 ops, Mat / QImage | 2.17 ms / 2.58 ms |

The handle path adds almost nothing per op, and dropping conversions halves
the chain. With the synthetic source (drawing is CPU-heavy) the end-to-end gain
is 16%; a camera or file source would make the pipeline a larger share. No
handles leak in any variant. Not compared with Python/PySide yet.

## Notes

- Don't name a namespace `cvlab.cv`: it becomes the C++ namespace `cvlab::cv`
  and hides `::cv::Mat` in generated code. The JIT tolerates it, AOT doesn't.
- `bb build <target>` uses a module cache per target (`target/_cache/<name>`). A
  shared cache made the second target's build fail in the JIT linker while
  it loaded `cljn_qt/resource.o`.
- No camera in the sandbox. Tests cover the camera path only as the
  "camera not available" error.
- `target/qt.main` (from `bb run qt.main`) is the AOT binary. It links `libcvlab.so`
  from the same directory, so run it through `bb run` (which sets
  `LD_LIBRARY_PATH`) or set that yourself. It stays up until the window is
  closed; offscreen it runs until killed.
- Not measured: startup time to first frame, or a comparison with an
  equivalent Python/PySide script (plan open question 3). `bb bench` covers
  per-frame cost only.
- `bb test core` runs pipeline, engine, scene and view-model tests without
  cljn-qt. `bb test qt` runs spike, panel, window, canvas and detect offscreen.
  The benchmark is separate.

# cljn-cv-lab

An OpenCV desktop demo in ClojureNative (jank) with
[cljn-qt](https://github.com/jasalt/cljn-qt). See [plan.md](plan.md).

Status: plan steps 0–5. A window shows the test pattern, a camera or a video
file. A worker thread (`cljn-qt.task/worker`) grabs each frame and runs it
through the pipeline; the GUI thread only shows the newest frame, so a slow
pipeline lowers the frame rate without freezing the window. The pipeline is an
atom of step maps, shown in a side panel (sliders, toggles, add/remove) that is
a view of that atom. The Snapshot button saves the frame on screen as a PNG in
`snapshots/`.

## Layout

```
../clojurenative  ../cljn-qt  cljn-cv-lab/
                               ├─ native/cvlab/cvlab.{hpp,cpp}  # all OpenCV code -> target/libcvlab.so
                               ├─ src/cvlab/vision.jank         # sources + ops on Mat handles, ex-info errors
                               ├─ src/cvlab/pipeline.jank       # pipeline atom, defmulti steps, run-pipeline
                               ├─ src/cvlab/panel.jank          # side panel: view of the pipeline atom
                               ├─ src/cvlab/main.jank           # window, worker, snapshot
                               ├─ test/cvlab/*_test.jank        # offscreen, no camera needed
                               └─ scripts/env.sh                # flags; builds libcvlab.so
```

Only `opencv2/core.hpp` (for `cv::Mat`) is visible to ClojureNative; imgproc
and videoio stay inside `libcvlab.so`, so the JIT parses little OpenCV
(plan §5).

## Running

Everything runs inside `devenv shell`. ClojureNative, Qt 6.11 and OpenCV 4.13
come from one nixpkgs pin.

```sh
devenv shell -- ./dev                  # JIT + nREPL (.nrepl-port), test pattern
devenv shell -- ./dev --camera 0       # or --file clip.avi (loops)
devenv shell -- ./run main             # AOT binary target/main (no nREPL)
devenv shell -- ./run-tests            # offscreen AOT tests
```

From the REPL:

See `examples/repl_demo.jank` for a tour. In short:

```clojure
(in-ns 'cvlab.main)
(swap! p/pipeline assoc-in [1 :k] 15)  ; the next frame and the panel follow
(p/add-step! :threshold)
(p/set-step! :gray (fn [img _] ...))   ; redefine a step (defmethod doesn't work over nREPL)
(set-source! {:kind :file :path "target/window-test.avi"})
(snapshot!)                            ; => "snapshots/cvlab-20261218-....png"
@state                                 ; {:worker :spec :frames :fps :proc-ms :error}
```

`process` runs on the worker thread (don't touch widgets in it). It gets a
frame handle and returns one. If it returns a new handle,
the loop releases the input. Release any intermediates yourself, as above:
frames are about 1 MB each and the finalizer runs too late at 30 fps.

## Overlays and face detection

The view is `cvlab.canvas`, a paint widget with `:image` and `:text` next to
`:polyline` (see `docs/paint-image.md`). One command list draws the frame and
the overlays; `canvas/fit` maps frame pixels to widget pixels. Pipeline ops
can `annotate`: the `:faces` op runs a Haar cascade (`cvlab.vision/detect-faces`,
inside `libcvlab.so`, on a copy shrunk to 320 px) and returns rects as plain
maps, which the window turns into boxes and labels. It is off by default and is
first in the list, so it looks at the unfiltered frame. Tick it in the panel.
`scripts/fetch-fixtures.sh` downloads `lena.jpg` for `detect-test`; offline,
that part is skipped.

## Mat handles and a benchmark

Frames are `cv::Mat` resource handles (`native/cvlab/mat_handle.hpp`, shaped
like `cljn-qt.resource`'s `QImage` handles). Ops take and return Mats, so
nothing converts between steps. Only the display (`mat_view` wraps the Mat's
buffer without copying) and snapshots touch Qt types. The `image-*` ops on
`QImage` handles remain as the baseline.

`./run-bench` (AOT, 640×480 BGR, gray → blur 5 → canny, this VM, 400 frames):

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
- `build.sh` uses a module cache per target (`target/_cache/<name>`). A
  shared cache made the second target's build fail in the JIT linker while
  it loaded `cljn_qt/resource.o`.
- No camera in the sandbox. Tests cover the camera path only as the
  "camera not available" error.

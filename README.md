# cljn-cv-lab

An OpenCV desktop demo in ClojureNative (jank) with
[cljn-qt](https://github.com/jasalt/cljn-qt). See [plan.md](plan.md).

Status: plan steps 0–3. A window shows the test pattern, a camera or a video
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
                               ├─ src/cvlab/cv.jank             # sources + ops, QImage handles, ex-info errors
                               ├─ src/cvlab/pipeline.jank       # pipeline atom, defmulti steps, run-pipeline
                               ├─ src/cvlab/panel.jank          # side panel: view of the pipeline atom
                               ├─ src/cvlab/main.jank           # window, worker, snapshot
                               ├─ test/cvlab/*_test.jank        # offscreen, no camera needed
                               └─ scripts/env.sh                # flags; builds libcvlab.so
```

OpenCV headers are compiled only into `libcvlab.so`. ClojureNative includes
`cvlab.hpp`, which uses only Qt types, so the JIT never parses OpenCV
templates (plan §5). Frames are cljn-qt `QImage` resource handles.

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

## Notes

- `build.sh` uses a module cache per target (`target/_cache/<name>`). A
  shared cache made the second target's build fail in the JIT linker while
  it loaded `cljn_qt/resource.o`.
- No camera in the sandbox. Tests cover the camera path only as the
  "camera not available" error.

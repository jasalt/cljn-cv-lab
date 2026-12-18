# cljn-cv-lab

An OpenCV desktop demo in ClojureNative (jank) with
[cljn-qt](https://github.com/jasalt/cljn-qt). See [plan.md](plan.md).

Status: plan steps 0–1. A window shows the test pattern, a camera or a video
file. A `QTimer` grabs each frame, runs it through `cvlab.main/process`, and
shows the result. You can redefine `process` from the REPL while it runs.

## Layout

```
../clojurenative  ../cljn-qt  cljn-cv-lab/
                               ├─ native/cvlab/cvlab.{hpp,cpp}  # all OpenCV code -> target/libcvlab.so
                               ├─ src/cvlab/cv.jank             # sources + ops, QImage handles, ex-info errors
                               ├─ src/cvlab/main.jank           # window, QTimer frame loop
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

```clojure
(in-ns 'cvlab.main)
(defn process [img]                    ; next frame uses it
  (let [g (cv/gray img)]
    (try (cv/canny g 50 150) (finally (r/release! g)))))
(set-source! {:kind :file :path "target/window-test.avi"})
@state                                 ; {:source :spec :frames :fps :error}
```

`process` gets a frame handle and returns one. If it returns a new handle,
the loop releases the input. Release any intermediates yourself, as above:
frames are about 1 MB each and the finalizer runs too late at 30 fps.

## Notes

- `build.sh` uses a module cache per target (`target/_cache/<name>`). A
  shared cache made the second target's build fail in the JIT linker while
  it loaded `cljn_qt/resource.o`.
- No camera in the sandbox. Tests cover the camera path only as the
  "camera not available" error.

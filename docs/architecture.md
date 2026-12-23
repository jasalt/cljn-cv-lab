# Architecture

One toolkit-free core, two thin GUI shells. The [ADRs](adr/README.md) record
the decisions, and the [original design sketch](history/2026-12-18-plan.md) is
kept for history.

## Layout

```
                  cljn-cv-lab/
                   ├─ native/cvlab/cvlab.{hpp,cpp}  # OpenCV only -> target/libcvlab.so
                   ├─ native/cvlab/qt_bridge.cpp    # Qt image bridge -> target/libcvlab_qt.so
                   ├─ native/cvlab/mat_handle.hpp   # convert<cv::Mat> resource handle
                   │  shared core: no Qt, no ImGui (bb check:boundary)
                   ├─ src/cvlab/vision.jank         # sources + ops on Mat handles, ex-info errors
                   ├─ src/cvlab/pipeline.jank       # pipeline atom, defmulti steps, run-pipeline
                   ├─ src/cvlab/engine.jank         # frame worker, latest frame, snapshots
                   ├─ src/cvlab/{scene,layout,cli,view_model}.jank  # scene data, sizes, options, UI data
                   ├─ src/cvlab/live.jank           # traffic app: settings, offset, drawing, readouts
                   │  shells: one per toolkit, same design
                   ├─ src/cvlab/qt/                 # retained: main, panel, canvas, image
                   ├─ src/cvlab/imgui/              # immediate: main, panel, canvas, texture
                   ├─ src/cvlab/web/                # browser: traffic.web, MJPEG + SVG overlays, no Qt or ImGui (in progress)
                   │  jank-imgui additions (project-local, upstreamable)
                   ├─ ext/jank-imgui/               # overlay units, harness, upstream.edn
                   ├─ bench/cvlab/bench.jank        # bb bench: Mat vs QImage handles
                   ├─ test/cvlab/**                 # offscreen / headless, no camera needed
                   ├─ docs/adr/                     # architecture decisions
                   └─ bb.edn, bb/                   # tasks and build logic (Babashka only)
```

Only `opencv2/core.hpp` (for `cv::Mat`) is visible to ClojureNative; imgproc
and videoio stay inside `libcvlab.so`, so the JIT parses little OpenCV.

## Retained and immediate, side by side

The shells share `cvlab.engine`, `cvlab.pipeline`, `cvlab.scene`,
`cvlab.layout` and `cvlab.view-model`; only the toolkit code differs.
[ADR](adr/2026-12-19-gui-shells-and-shared-core.md) has the reasoning.

| Concern | Qt shell (retained) | ImGui shell (immediate) |
|---|---|---|
| New frame from the worker | `notify!` → `qt/later!` → `engine/take-latest!` → `canvas/update!` ([`qt/main`](../src/cvlab/qt/main.jank) `refresh!`) | `notify!` → `backend/wake!`; each frame starts with `(engine/take-latest!)` ([`imgui/main`](../src/cvlab/imgui/main.jank) `root`) |
| Status line | `add-watch` on `engine/state` → `qt/set! :text` (`status-changed!`) | `(ui/text (vm/status-text …))` every frame |
| Panel | `ui/mount!` with `:watch [p/pipeline]`, keyed nodes, memoized handlers ([`qt/panel`](../src/cvlab/qt/panel.jank)) | `doseq` over `(vm/panel-model …)`, `:on-change` fires in the same call ([`imgui/panel`](../src/cvlab/imgui/panel.jank)) |
| Image display | zero-copy `QImage` view over the Mat buffer ([`qt/canvas`](../src/cvlab/qt/canvas.jank)) | upload to one GL texture per new frame, then draw-list `image` ([`imgui/texture`](../src/cvlab/imgui/texture.jank), [`imgui/canvas`](../src/cvlab/imgui/canvas.jank)) |
| REPL `swap!` on the pipeline | reaches widgets through the watch | visible on the next frame, no wiring |
| Widget identity | object names / keys (`step-<k>-on`) | ID stack (`with-id k`) |
| State only the UI holds | widget properties (combo index, slider positions) | none: the add combo's choice is a shell atom |
| Threading from the REPL | `qt/gui` | `main/ui!` (runs at the start of the next frame) |
| Tests | offscreen widgets, `QWidget::grab` | bare ImGui context, simulated input, draw-list vertex counts |

jank-imgui lacks some things this app needs (`:on-change`, scoped ids, combo
over items, draw-list primitives, textures, cross-thread wake-up). They live in
[`ext/jank-imgui/`](../ext/jank-imgui/README.md) as additive, upstreamable units
and are not submitted upstream yet.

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

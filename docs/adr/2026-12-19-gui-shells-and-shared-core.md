# ADR: Two GUI shells (Qt retained, ImGui immediate) over one toolkit-free core

- Date: 2026-12-19
- Status: Accepted, implemented
- Related: all other ADRs in this directory (see [README](README.md))

## Context

cljn-cv-lab is a Qt app (cljn-qt). We want a second front end on
`../jank-imgui` (Dear ImGui) that looks and behaves the same. The point is a
side-by-side comparison of **retained-mode** (Qt: widgets are long-lived
objects, and data changes have to be pushed into them) and **immediate-mode**
(ImGui: the whole UI is a function called every frame, and widget return
values are the events) UI code for one domain.

What is already toolkit-free, or nearly so:

- `cvlab.pipeline` (steps, specs, `run`, `annotate`).
- `cvlab.vision`, except `cljn-qt.resource` (`r/release!`) and the QImage
  `image-*` ops.
- `native/cvlab/cvlab.{hpp,cpp}`, except `QString`/`QImage` in signatures.
  `mat_handle.hpp` builds on `jqt::res`.
- About 70% of `cvlab.main`: source lifecycle, `produce-frames`, the latest
  result slot, `current`, fps counting, status text, snapshot,
  `parse-args`. Only `task/worker`, `qt/later!`, `QDir`/`QDateTime` and the
  widget tree are Qt.
- `main/draw` and `shape->commands` already return a **display list as
  data**. `canvas/fit` and `canvas/validate` are toolkit-free apart from
  `jqt_paint.valid_color`.

## Decision

### The boundary

**The core never requires `cljn-qt.*` or `imgui.*`, and never includes a Qt,
GLFW, GL or ImGui header. A shell renders the core's data and calls the
core's actions. Nothing else crosses.**

We deliberately do **not** write a neutral UI DSL that both toolkits render.
It would hide the very paradigm difference we want to show, and it would cost
more than the about 100 lines of view code each shell needs. Shared data,
separate views.

### Namespace and file layout (target)

```
src/cvlab/                       ; core: toolkit-free
  vision.jank                    ; OpenCV via libcvlab.so; Mat handles (no cljn-qt)
  pipeline.jank                  ; unchanged
  engine.jank                    ; sources, worker, slot, current, fps, errors, snapshot
  scene.jank                     ; display-list format: fit, validate, parse-color
  view_model.jank                ; status-text, frame-scene, panel-model, source-items
  layout.jank                    ; shared design constants (sizes, labels, colours)
  cli.jank                       ; parse-args
src/cvlab/qt/                    ; retained shell (cljn-qt)
  main.jank  canvas.jank  panel.jank  dev_main.jank
src/cvlab/imgui/                 ; immediate shell (jank-imgui + ext overlay)
  main.jank  canvas.jank  panel.jank  texture.jank  dev_main.jank
native/cvlab/
  cvlab.hpp/.cpp                 ; -> target/libcvlab.so (OpenCV only, std::string)
  mat_handle.hpp                 ; self-contained jank opaque-box handle for cv::Mat
  qt_bridge.hpp/.cpp             ; -> target/libcvlab_qt.so (mat_view, QImage ops)
ext/jank-imgui/                  ; project-local jank-imgui additions (overlay ADR)
test/cvlab/                      ; core tests: no Qt, no ImGui on the module path
test/cvlab/qt/                   ; existing Qt tests, moved
test/cvlab/imgui/                ; headless ImGui tests
bench/cvlab/bench.jank           ; Qt flavour (QImage baseline): module path "qt"
bb.edn, bb/cvlab/*.clj           ; all scripts (babashka ADR)
```

### Module paths ("flavours")

| Flavour | Module path | Native libs |
|---|---|---|
| `core` | `src:test` | `libcvlab.so`, opencv_core |
| `qt` | `src:test:bench:$CLJN_QT_SRC` | + `libcvlab_qt.so`, Qt6Widgets |
| `imgui` | `src:test:ext/jank-imgui/src:ext/jank-imgui/test:$JANK_IMGUI_SRC` | + imgui, imgui_glfw, imgui_opengl2, glfw, GL |

All three flavours share `src/`, so the boundary is enforced by
`bb check:boundary` (babashka ADR), which greps the core files for forbidden
requires and includes. The `core` flavour build also enforces it: if a core
namespace requires cljn-qt, `bb test core` fails to compile.

Entry namespaces: `cvlab.qt.main`, `cvlab.qt.dev-main`, `cvlab.imgui.main`,
`cvlab.imgui.dev-main`. `cvlab.main` and `cvlab.dev-main` go away. The README
and `examples/repl_demo.jank` point at the new names.

### Same UI design in both shells

Both shells must show the same window. ImGui widgets look like ImGui, but the
content, order, labels and behaviour match:

```
┌ cljn-cv-lab ─────────────────────────────────────┬──────── 250 px ─┐
│ Source: [Test pattern ▾]              [Snapshot] │ Pipeline         │
│ ┌──────────────────────────────────────────────┐ │ ☐ face detect  × │
│ │                                              │ │   n ──●─── 3     │
│ │       frame + overlays (scene)               │ │ ☑ grayscale    × │
│ │                                              │ │ ☑ gaussian blur× │
│ └──────────────────────────────────────────────┘ │   k ──●─── 5     │
│ test pattern · 29.8 fps · pipeline 3.1 ms · …    │ [threshold ▾][+ add]
└──────────────────────────────────────────────────┴──────────────────┘
```

Where everything comes from:

- Sizes, labels, colours: `cvlab.layout`.
- Status line: `view-model/status-text`.
- Canvas content: `view-model/frame-scene`.
- Panel rows: `view-model/panel-model`.
- Source combo items: `view-model/source-items`.
- Add-step combo items: `view-model/add-items`.

A shell must not hard-code any of these.

### What each paradigm shows (the showcase table, to go in the README)

| Concern | Qt shell (retained) | ImGui shell (immediate) |
|---|---|---|
| New frame from the worker | `notify!` → `qt/later!` → `engine/take-latest!` → `canvas/update!` | `notify!` → `backend/wake!`; each frame starts with `(engine/take-latest!)` |
| Status line | `add-watch` on `engine/state` → `qt/set! :text` | `(ui/text (vm/status-text …))` every frame |
| Panel | `ui/mount!` + `:watch [p/pipeline]`, keyed nodes, memoized handlers so unchanged branches skip reconciliation | `doseq` over `(vm/panel-model …)`; `:on-change` fires in the same call |
| Image display | zero-copy `QImage` view over the Mat buffer | upload to a GL texture once per new frame, then draw-list `image` |
| REPL `swap!` on the pipeline | reaches widgets through the watch | visible on the next frame, no wiring |
| Widget identity | object names / keys (`step-<k>-on`) | ID stack (`with-id k`) |
| State that only the UI holds | widget properties (combo index, slider positions) | none: the add combo's choice lives in a shell atom |

## Consequences

- `cvlab.main`, `cvlab.panel` and `cvlab.canvas` are replaced by
  `cvlab.qt.*` plus core namespaces. Tests move accordingly (Qt shell ADR).
- One `src/` tree, three module paths. AOT build caches are per target
  already (`target/_cache/<name>`), so Qt and ImGui builds don't share module
  objects. That matters because of
  docs/upstream-issues/2026-12-19-aot-object-dso-handle-out-of-range.
- The QImage benchmark baseline stays, but it moves to the `qt` flavour,
  because it is about Qt.
- A third shell (e.g. FTXUI in the terminal via commons `ftxui-sys`) would
  reuse the whole core. This is not planned, but the boundary allows it.

## Alternatives rejected

- **A neutral hiccup UI rendered by both toolkits.** It hides the
  retained/immediate difference and needs a reconciler or an interpreter for
  ImGui. Rejected.
- **Two repositories.** The core would need packaging. Rejected for a demo.
- **Making the ImGui shell retained-ish (caching widgets).** It defeats the
  showcase. Rejected.

## Implementation notes

All steps are done. Step 8 produced six PR drafts that are not filed.

- Steps 0-6 landed as the epic `cljn-cv-lab-qe8`: Babashka tasks, ClojureNative
  pinned (now via a plain Nix flake, not devenv), Mat ownership separated from
  the Qt bridge, shared `engine`/`scene`/`view-model`/`layout`/`cli`, the
  boundary check, the pinned ImGui build, the overlay and the ImGui shell. Each
  has its own ADR with the deviations found by compiling.
- The comparison table above is in the README, with links to the functions.
  The README shows one real-window screenshot per shell (`docs/img/qt.png`,
  `docs/img/imgui.png`, captured under Xvfb from the AOT binaries; same layout).
- `examples/repl_demo.jank`: all 21 forms evaluate against both `bb dev qt`
  and `bb dev imgui` over nREPL (with the namespace sent per eval, as editors
  do). Only the UI-thread hop differs: `qt/gui` vs `main/ui!`.
- Entry points: `bb dev qt|imgui`, `bb run qt.main|imgui.main`.

# ADR: Qt retained-mode shell (`cvlab.qt.*`)

- Date: 2026-12-19
- Status: Implemented
- Parent: [gui-shells-and-shared-core](2026-12-19-gui-shells-and-shared-core.md)
- Depends on: native layer, engine, view-model ADRs

## Context

The existing app becomes one of two shells. This is mostly a move-and-thin
refactor. Behaviour and tests must not regress.

## Decision

### Files

| New | From | Keeps |
|---|---|---|
| `src/cvlab/qt/main.jank` | `cvlab.main` | `ui`, `set-source!` (→ `engine/start!` on the GUI thread), `-main`, widget atoms `view`/`status` |
| `src/cvlab/qt/canvas.jank` | `cvlab.canvas` | `CvlabCanvas` widget, `make`, `update!`, the scene renderer (`draw!`) |
| `src/cvlab/qt/panel.jank` | `cvlab.panel` | `view`, `handlers`, `mount!`; iterates `vm/panel-model` |
| `src/cvlab/qt/image.jank` | QImage half of `cvlab.vision` | see native ADR |
| `src/cvlab/qt/dev_main.jank` | `cvlab.dev-main` | nREPL start |
| `test/cvlab/qt/*_test.jank` | `test/cvlab/*` (except the moved core tests) | object-name selectors unchanged |

### Wiring (the retained-mode story, keep it explicit and commented)

```clojure
;; cvlab.qt.main/ui, after the widgets exist:
(engine/set-notify! #(qt/later! 0 (fn [] (when (engine/take-latest!)
                                           (canvas/update! @view)))))
;; Push status changes into the label: retained widgets need to be told.
(add-watch engine/state ::status
           (fn [_ _ old new] (when (not= old new) (qt/later! 0 show-status!))))
(add-watch engine/current ::status (fn [& _] (qt/later! 0 show-status!)))
```

The canvas paint handler is a var, `#'draw`, set to
`(fn [_ w h] (vm/frame-scene @engine/state @engine/current w h))`, so a REPL
redefinition still applies.

Remove the watches in the window's destroy path, or make `show-status!`
a no-op once `@status` is not `qt/alive?`.

### Canvas renderer

`cvlab.qt.canvas` keeps its `cpp/raw` drawing helpers (`image` via
`cvlab::qt::mat_view`, `text`). The `jqt_paint.polyline` and
`jqt_paint.fill` calls stay. Validation moves to `cvlab.scene/validate`.
Colour conversion in C++ stays `jqt_paint::color`: it accepts a superset of
`#rgb`/`#rrggbb`, and validation has already restricted the input.

Optional follow-up, not required: upstream `:image`/`:text` into
`cljn-qt.paint` (`docs/paint-image.md`), and then make `cvlab.qt.canvas` a thin
adapter.

### Tests

- Move `panel_test`, `window_test`, `canvas_test`, `detect_test` and
  `spike_test` to `test/cvlab/qt/` with namespaces `cvlab.qt.*-test`. Rename
  the `bb` test targets accordingly (babashka ADR).
- Switch Mat-leak checks to `cv/live-count`. QImage leak checks keep
  `r/live-count`.
- `window_test`:
  - `(intern 'cvlab.main 'process …)` becomes
    `(intern 'cvlab.engine 'process …)`;
  - the `task/status` check becomes `(some? (:worker @engine/state))`;
  - `main/state` becomes `engine/state`.
- `pipeline_test` is toolkit-free once it uses `cv/live-count`. It moves to
  the core flavour.
- `detect_test`: its non-UI half (detect on a photo, rect maps, the error
  path) can split into a core test. The overlay-on-screen half stays in Qt.
  Do the split only if it is cheap; otherwise keep the test in Qt.
- `bench` stays in the `qt` flavour (it measures QImage against Mat). Its
  `require` becomes `cvlab.qt.image`.

The success lines stay the same.

## Consequences

- No `cljn-qt.task` dependency.
- The Qt shell is about 250 lines, down from about 520 (`main` + `panel` +
  `canvas`).

## Validation

- `bb test qt` is green with all moved tests.
- Manual: `devenv shell -- bb dev qt`. Then over nREPL,
  `(swap! cvlab.pipeline/pipeline conj {:op :threshold :t 90})` updates the
  frame and the panel.
- `bb check:boundary` passes.

## Implementation notes

Frame notifications refresh the canvas and status together. A state watch
pushes source/error changes and shows saved paths synchronously on the GUI
thread. The canvas forget hook removes the watch and cancels capture.
All five Qt tests passed offscreen. `bb dev qt` also needs the AOT runtime
library path for the Qt bridge's dependency on libcvlab.

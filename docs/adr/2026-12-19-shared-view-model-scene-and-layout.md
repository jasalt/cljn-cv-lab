# ADR: Shared view model, scene format and layout constants

- Date: 2026-12-19
- Status: Implemented
- Parent: [gui-shells-and-shared-core](2026-12-19-gui-shells-and-shared-core.md)

## Context

The "same UI design" requirement holds only if both shells get every visible
decision from the same place: what the panel shows, what the canvas draws,
the status line text, the sizes and the labels. Today those decisions are
spread across Qt code:

- `main/status-text`, `main/draw` and `main/shape->commands`;
- `panel/view`, which looks up `p/specs` while it builds Qt hiccup;
- `main/source-items`;
- the sizes passed to `qt/make`.

## Decision

Three pure namespaces with no state, no I/O and no toolkit. Each returns plain
data that is easy to test in the `core` flavour.

### `cvlab.scene`: the display-list format

The command vocabulary is unchanged from today's canvas:

```clojure
[:background color]
[:image mat]                       ; or [:image mat {:fit :contain|:stretch}]
[:polyline color width [[x y] ...]]
[:text color size [x y] string]    ; [x y] = baseline-left, as QPainter::drawText
```

Colours are strings of the form `"#rgb"` or `"#rrggbb"`. That is narrower than
QColor's names on purpose, so both renderers accept exactly the same set.

```clojure
(defn parse-color "\"#rrggbb\"/\"#rgb\" -> [r g b] 0-255, or nil." [s])
(defn fit "Moved from cvlab.canvas, unchanged." [iw ih w h])
(defn image-rect "Rect {:x :y :width :height} for an :image command in a w x h area." [cmd w h])
(defn validate "Moved from cvlab.canvas; colours checked with parse-color, not jqt_paint." [cmds])
```

The error messages and `{:index :command}` ex-data stay the same as today
(canvas_test checks them). `validate` uses `cv/mat?` and `cv/released?` for
`:image`.

Renderers (one per shell) must:

1. validate the whole list first, so a bad list draws only the background;
2. paint the **last** `:background` first;
3. draw the other commands in order.

The `:text` anchor convention is baseline-left. ImGui's `AddText` takes the
top-left corner, so the ImGui renderer subtracts the font's ascent
(`ImGui::GetFontSize() * 0.8` is acceptable; document what you pick).

### `cvlab.view-model`: what is shown

```clojure
(defn status-text
  "Moved from cvlab.main/status-text. Takes the engine state and current
   values (not atoms), so it is pure."
  [engine-state current])

(defn frame-scene
  "Moved from cvlab.main/draw + shape->commands. Scene for a w x h canvas."
  [engine-state current w h])

(defn source-items
  "[{:text :value spec}], test pattern and Camera 0, plus extra file specs."
  [extra-specs])

(def add-items
  "[{:text label :value op}] sorted by op, for the add-step combo."
  ...)

(defn panel-model
  "The side panel as data, in pipeline order:
   [{:key step-key :label \"gaussian blur\" :on? true
     :params [{:key :k :label \"k\" :min 1 :max 31 :value 5
               :id \"step-1-k\"}]}]
   :id strings follow today's object-name scheme (step-<key>-<param>), so
   both shells use the same widget ids (Qt object names, ImGui ID labels)."
  [steps])
```

Shell actions call `cvlab.pipeline` directly (`update-step!`,
`remove-step!`, `add-step!`). There's no separate action layer, because the
pipeline functions already are the actions.

### `cvlab.layout`: the shared design

```clojure
(def window {:title "cljn-cv-lab" :width 1080 :height 640})
(def side   {:width 250 :spacing 6})
(def canvas {:min-width 320 :min-height 240})
(def colors {:canvas-bg "#202020" :frame-bg "#000000"
             :overlay "#ffcc00" :placeholder-text "#c0c0c0"})
(def text   {:source "Source:" :snapshot "Snapshot" :pipeline "Pipeline"
             :add "+ add" :remove "×" :no-frame "No frame yet" :no-source "No source: "})
(def overlay {:line-width 2 :label-size 14})
```

`view-model` reads `colors`, `text` and `overlay`. Shells read `window`,
`side`, `canvas` and `text`.

### `cvlab.cli`

`parse-args` moves unchanged from `cvlab.main`. Both shells' `-main` use it.

## Consequences

- `cvlab.qt.panel/view` iterates `panel-model` instead of `p/specs`. Its Qt
  hiccup and object names stay the same, so `panel_test` keeps its selectors.
- `canvas_test`'s validation checks move to a core `scene_test`. The pixel
  checks stay in the Qt canvas test.
- Look-and-feel differences (fonts, widget chrome) are accepted. Layout,
  content, order and behaviour are not allowed to differ.

## Validation

Core tests (flavour `core`):

- `test/cvlab/scene_test.jank`: the parse-color table; `fit` (letterbox
  both ways, zero size); `validate` (moved assertions: colour, size, index in
  data, released Mat); `image-rect` for `:contain` and `:stretch`.
  Success line: `scene format, fit and validation passed`.
- `test/cvlab/view_model_test.jank`:
  - `panel-model` of the default pipeline (labels, ids, `:on?`, values with
    defaults applied);
  - `frame-scene` with no frame, with an error, and with a frame plus 2
    shapes (2 polylines and 2 texts, in canvas coordinates);
  - `status-text` for each source kind, and with a snapshot or an error.

  Success line: `view model passed`.

## Implementation notes

`cli/default-source` is shared by argument parsing and the source list.
`layout/canvas` is the minimum size map (`:width`, `:height`). The panel
uses operation defaults for missing parameters. Core scene, view-model and
pipeline tests passed without cljn-qt; all five Qt tests passed offscreen.

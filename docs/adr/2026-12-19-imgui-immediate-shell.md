# ADR: ImGui immediate-mode shell (`cvlab.imgui.*`)

- Date: 2026-12-19
- Status: Accepted, implemented
- Parent: [gui-shells-and-shared-core](2026-12-19-gui-shells-and-shared-core.md)
- Depends on: engine, view-model, [jank-imgui-local-overlay](2026-12-19-jank-imgui-local-overlay.md),
  [babashka-build-and-tasks](2026-12-19-babashka-build-and-tasks.md) (imgui flavour)

## Context

`../jank-imgui` (kylc/jank-imgui at `424e641`) provides:

- `imgui.ui`: windows, children, text, button, checkbox, combo via
  `with-combo`/`selectable`, `with-scope` (style, colour, id), layout
  helpers;
- `imgui.plot`;
- `imgui.backend.glfw-opengl2/run`: it blocks on the calling thread, calls
  `(app)` each frame, and idles with `glfwWaitEventsTimeout` when
  `:idle-frame-rate` is set.

It is missing sliders, a disabled scope, draw-list drawing, textures, a
cross-thread wake-up, and change events for inputs. The overlay ADR adds
those, project-locally.

## Decision

### Files

```
src/cvlab/imgui/main.jank      ; root, frame-start, -main, ui! queue
src/cvlab/imgui/panel.jank     ; side panel from vm/panel-model
src/cvlab/imgui/canvas.jank    ; scene renderer onto the window draw list
src/cvlab/imgui/texture.jank   ; cv::Mat -> GL texture (one texture, reused)
src/cvlab/imgui/dev_main.jank  ; nREPL + main
test/cvlab/imgui/*_test.jank   ; headless (no GLFW/GL) ImGui-context tests
```

Requires: `[imgui.ui :as ui]`, `[imgui.staging.ui :as uix]`, `[imgui.draw :as draw]`,
`[imgui.backend.glfw-opengl2 :as backend]`, `[imgui.staging.backend.glfw-opengl2 :as bx]`,
plus the core.

### The frame (the immediate-mode story, keep it explicit and commented)

```clojure
(defn root []
  (drain-ui-queue!)                      ; REPL work that must run on the UI thread
  (when (engine/take-latest!)            ; pull, don't get pushed
    (texture/sync! (:frame @engine/current)))
  (let [st @engine/state cur @engine/current
        [w h] (ui/display-size)
        side-w (:width layout/side)]
    (ui/with-window {:name "cljn-cv-lab" :pos [0 0] :size [w h]
                     :window-flags #{:no-decoration :no-saved-settings}}
      (ui/with-child {:name "left" :size [(- w side-w 24) 0]}
        (top-bar st)                     ; "Source:" combo … Snapshot button
        (canvas/draw! (vm/frame-scene st cur cw ch) …)  ; fills avail minus status height
        (ui/text (vm/status-text st cur)))
      (ui/same-line)
      (ui/with-child {:name "side" :size [side-w 0]}
        (panel/draw)))))
```

- **Wake-up:** `(engine/set-notify! bx/wake!)`, where `bx/wake!` calls
  `glfwPostEmptyEvent`, which GLFW documents as callable from any thread. Run
  with `:idle-frame-rate 10`. Frames then render when there is input, when a
  new camera frame arrives, or at 10 Hz otherwise.
- **Source combo:**
  `(uix/combo {:label "##source" :items (vm/source-items files) :value (:spec st) :on-change engine/start!})`.
- **Snapshot:** `(ui/button {:label (:snapshot layout/text) :on-click #(engine/snapshot!)})`.
  `snapshot!` is UI-thread only, and the button handler runs on the UI
  thread.
- **Window size:** `backend/run {:name … :width 1080 :height 640}` from
  `layout/window`.

### Panel

Rows come from `vm/panel-model`. Each row is scoped with
`(uix/with-id (str key))`. A row has:

- a checkbox whose `:on-change` calls `(p/update-step! key assoc :on? v)`;
- `same-line`, then right-aligned `×` button that calls `p/remove-step!`;
- one line per parameter inside `(uix/with-disabled (not on?) …)`:
  `(ui/text label)`, `same-line`,
  `(uix/slider-int {:label (str "##" id) :value value :min min :max max :format "" :on-change …})`,
  `same-line`, `(ui/text (str value))`.

The empty `:format` and the separate value label keep the Qt layout. The add
row is `(uix/combo {:label "##add-op" :items vm/add-items :value @add-op
:on-change #(reset! add-op %)})` plus a `+ add` button. `add-op` is the
shell's only UI-held state, a `defonce` atom.

### Canvas renderer

`cvlab.imgui.canvas/draw!` does this, in order:

1. Validate the scene with `scene/validate`.
2. Reserve the area with `ui/dummy [cw ch]` after reading
   `ui/cursor-screen-pos` as origin `[ox oy]`.
3. Draw on the window draw list with `imgui.draw`, offsetting every
   coordinate by the origin:
   - `:background` → `draw/rect-filled`;
   - `:image` → `draw/image` with the texture ref from
     `cvlab.imgui.texture` and `scene/image-rect`;
   - `:polyline` → `draw/polyline`;
   - `:text` → `draw/text`, converting baseline to top
     (`y - 0.8 * font-size`; see the view-model ADR).

An `:image` whose Mat isn't the one in the texture is an error. The only
scene with an image is `vm/frame-scene`, and its image is `(:frame current)`.
Assert this with `identical?` in the renderer, and draw nothing for the
image if the check fails.

### Texture

`cvlab.imgui.texture` keeps one GL texture id in a `defonce` atom and the
Mat it was last uploaded from, so `sync!` is a no-op for the same handle.

- `sync!` with a non-nil Mat calls `bx/update-texture!`. That function
  creates the texture lazily, because there's no GL context before the
  first frame.
- The pixel source is the Mat buffer. Pixel format: CV_8UC3 maps to
  `GL_BGR`, CV_8UC1 maps to `GL_LUMINANCE`.
- The row stride is `step / elemSize`, via `GL_UNPACK_ROW_LENGTH`, with
  `GL_UNPACK_ALIGNMENT 1`.
- A small `cpp/raw` helper in this namespace reads the `cv::Mat` fields (it
  includes `cvlab/mat_handle.hpp`; `cvlab.vision` is already loaded). It
  calls the overlay's generic C++ upload function, so no raw pointer crosses
  a ClojureNative fn boundary. See the overlay ADR, unit `texture-wake`.
- GL calls only happen inside `root`, on the main thread with the context
  current.

### Threads and the REPL

- `-main` calls `backend/run` on the main thread (GLFW requires it).
  `dev_main` starts nREPL with `jank.nrepl.server.core/background-main`
  first.
- nREPL evaluates on its own thread. REPL code must **not** call ImGui or GL.
  Atom changes (`swap! p/pipeline …`, `engine/start!`) are safe and show on
  the next frame, because `root` reads atoms every frame. That's the
  showcase.
- For UI-thread-only actions from the REPL (`engine/snapshot!`), use
  `cvlab.imgui.main/ui!`: `(ui! f)` queues f and calls `bx/wake!`, and
  `drain-ui-queue!` runs the queue at frame start. It returns a promise of
  the result.
- `root` is passed as `#'root`, so redefining `root`, `panel/draw` or
  `canvas/draw!` from the REPL takes effect on the next frame.

### Shutdown

`backend/run` returns after it destroys the GL context. `-main` then calls
`engine/shutdown!`. The GL texture went away with the context, so `texture`
only resets its atoms.

## Headless tests (no GLFW, no GL)

Use a bare ImGui context:

- `CreateContext`;
- `io.DisplaySize = 1080×640`, `io.DeltaTime = 1/60`;
- build the font atlas.

Check the vendored ImGui version (overlay ADR: `bb imgui:deps` pins it). For
ImGui ≥ 1.92 without a renderer backend, set
`io.BackendFlags |= ImGuiBackendFlags_RendererHasTextures` and ignore texture
requests, or call `io.Fonts->Build()` for older versions. Write down what
works in Implementation notes.

Use the overlay's generic harness
(`ext/jank-imgui/test/imgui_overlay/harness.jank`, ns `imgui-overlay.harness`),
so the imgui flavour's module path also includes `ext/jank-imgui/test`. Its
fixture `with-frame` runs
`NewFrame → (f) → Render` and returns `GetDrawData` as data:
`[{:texture-id :elem-count} …]` per command.

Clicks are simulated with `io.AddMousePosEvent` and
`io.AddMouseButtonEvent` across two frames. To know where to click, the panel
calls `(probe! id)` after each widget. `probe!` is a no-op var by default;
the test rebinds it to record `GetItemRectMin`/`GetItemRectMax` by the
`panel-model` `:id`. This seam is the only test-only hook in shell code.

Tests:

- `panel_test`, with the success line `imgui panel and pipeline atom stay in sync`:
  - the default pipeline renders a checkbox and sliders per step;
  - clicking a checkbox toggles `:on?`;
  - dragging a slider changes the value;
  - `×` removes a step;
  - add appends the chosen op;
  - a `swap!` from the test thread shows up on the next frame;
  - every `probe!` id is unique.
- `canvas_test`, with the success line `imgui canvas draws scenes on the draw list`:
  - a scene with an image produces a draw command with the fake texture id;
    the test sets the texture atom directly, without GL;
  - polylines and text add vertices;
  - an invalid scene draws only the background.
- `window_test` (engine plus root, headless), with the success line
  `imgui root pulls frames from the engine`:
  - stub `texture/sync!` to record its calls;
  - start the pattern source and call `root` in a loop for 1 s;
  - `:frames` > 0, `sync!` was called with new handles, status text is drawn;
  - the error path with a missing camera shows the error in the status text.

A real GLFW window smoke test is manual: `bb dev imgui`. Wayland works through
GLFW; there's no offscreen GL in CI.

## Consequences

- The shell is about 250 lines. The README gets the paradigm comparison table
  from the umbrella ADR, with links to these functions next to their Qt
  counterparts.
- Look differences such as ImGui's dark style and fonts are accepted. To get
  closer, apply `with-scope` colours from `layout/colors` for `window-bg`.

## Validation

- `bb test imgui` is green.
- Manual: `nix develop -c bb dev imgui`, then
  `(swap! cvlab.pipeline/pipeline conj {:op :threshold :t 90})` over nREPL
  updates the panel and frame. `(cvlab.imgui.main/ui! cvlab.engine/snapshot!)`
  saves a PNG.
- Take screenshots of both shells side by side for `docs/img/`.

## Implementation notes

Implemented in `src/cvlab/imgui/{main,panel,canvas,texture,probe,dev_main}.jank`
with headless tests in `test/cvlab/imgui/` (targets `imgui.panel-test`,
`imgui.canvas-test`, `imgui.window-test`, success lines "imgui panel and
pipeline atom stay in sync", "imgui canvas draws scenes on the draw list",
"imgui root pulls frames from the engine"). `bb test imgui` and the whole
suite pass. Checked under Xvfb: the window shows the frame, panel and status,
an `xdotool` click on a checkbox changes the frame, the Snapshot button writes
a PNG, and over nREPL a `swap!` of the pipeline and `main/ui!` both work.

Deviations found by compiling and running:

- **`probe!` lives in `cvlab.imgui.probe`**, not in the panel. Tests rebind it
  with `intern`, and both `panel` and `main` call it. The panel probes use the
  view model's ids (`step-<key>-on`, `step-<key>-<param>`, `add-op`, `add`),
  the same as the Qt object names.
- **Texture glue needs no native code of its own.** `texture.jank` passes the
  Mat's data address and stride to the staged `bx/update-texture!`. The only C++
  is two inline accessors (`pixels`, `stride`) in the module. `id-for` returns
  the texture id only for the Mat that was uploaded, so the canvas never draws a
  stale frame. `sync!` is replaced by a fake in the window test.
- **Canvas scenes invalid -> background only.** The error message is kept in
  `canvas/last-error` for the REPL.
- **`open!`, not `run!`**: `run!` clashes with a core var when referred.
- **New overlay unit `:item-width`** (`set-next-item-width`), needed for slider
  and combo widths. The harness gained `bare-frame` and `texture-commands`.
- **Regexes have no `(?i)`; promises have no timeout `deref`.** The window test
  uses `realized?`.
- **JIT mode (`bb dev imgui`) needs `GALLIUM_DRIVER=softpipe`.** Mesa's llvmpipe
  loads its own LLVM into the jank process and crashes (even upstream's `e01`
  crashes under `run-main`). AOT binaries are unaffected. `bb dev` sets it.
- **Stale AOT cache after rebuilding a native library**: cached objects bind to
  symbols in `libcvlab*.so`, so `bb/cvlab/jank.clj` now drops a target's cache
  when a native library is newer (this showed up as an unresolved
  `cvlab::qt::mat_view` in the Qt canvas test).
- The frame texture is released by destroying the GL context at exit;
  `texture/forget!` only drops the references.

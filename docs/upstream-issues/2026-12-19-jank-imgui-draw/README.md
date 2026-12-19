# jank-imgui: `imgui.draw`: window draw-list primitives

Status: drafted 2026-12-19 in cljn-cv-lab (bead `cljn-cv-lab-qe8.9`); **not filed**.
Unit `:draw` in `ext/jank-imgui/upstream.edn`. Suggested order: 5 of 6.
Upstream: [kylc/jank-imgui](https://github.com/kylc/jank-imgui), base `424e641`
(MPL-2.0, same as the overlay).

Duplicate check, 2026-12-19 (GitHub API, kylc/jank-imgui): 0 issues and 0 pull
requests in any state; HEAD is still the base commit `424e641`. Sibling
checkouts (`../commons/imgui-sys`, `../jankyard`) have no equivalent.

Depends on: None for the code. `image` is meant to be used with a texture id; see `texture-wake`.

## Suggested PR title

Add imgui.draw: draw-list primitives

## Suggested PR description

A new namespace for drawing on the current window's draw list, in screen
coordinates (use inside `with-window`):

```clojure
(draw/rect-filled [x1 y1] [x2 y2] "#202020")
(draw/rect        [x1 y1] [x2 y2] "#fff" {:thickness 2 :rounding 4})
(draw/line        [x1 y1] [x2 y2] "#ff0" 2)
(draw/polyline    [[0 0] [10 5] [20 0]] "#0f0" {:thickness 2 :closed? true})
(draw/text        [x y] "#fff" "label" {:size 14})
(draw/image       texture-id [x1 y1] [x2 y2] {:uv0 [0 0] :uv1 [1 1] :tint "#fff"})
(draw/with-clip-rect [x1 y1] [x2 y2] ...)   ; push/pop-clip-rect, balanced on throw
```

Colours are `"#rgb"`, `"#rrggbb"` or `[r g b a]` floats in 0-1 (`draw/color`;
anything else throws `invalid color`).

### Why

Plots upstream (`imgui.plot`) cover charts, but custom drawing (overlays on an
image, boxes, labels, a canvas) needs the draw list, which has no wrapper at all.
This is the smallest set that is useful: shapes, text, image, clipping.

### Compatibility

Additive: a new file, `src/imgui/draw.jank`, and one line in `bb.edn` to include it in the quickdoc sources.

### Files

`src/imgui/draw.jank` (new, about 100 lines, no `cpp/raw`), `bb.edn` (+1 quickdoc path); regenerate `API.md` with `bb quickdoc`.

## Tests

Upstream's only test (`test/imgui/main_test.jank`) is a failing FIXME
placeholder, so there is nothing to extend. The checks live in
`ext/jank-imgui/test/imgui_overlay/overlay_test.jank` (headless: a bare ImGui
context and simulated input, no GLFW or OpenGL; run with `bb test overlay-test`):

- `draw line|rect|rect-filled|polyline|text|image adds vertices` (vertex count read back from the draw data, compared with an empty frame).
- `polyline with one point draws nothing`, `color forms` (`#f00`, `#332211`, float vector), `invalid color throws`.
- `with-clip-rect restores clip when the body throws`.

Before filing, decide whether to include a headless test at all. It needs
`ext/jank-imgui/test/imgui_overlay/harness.jank` (about 100 lines), which could
be a separate PR or dropped.

## Reproduce the patch

On a throwaway clone (never the sibling checkout):

```sh
git clone https://github.com/kylc/jank-imgui /tmp/ji && git -C /tmp/ji checkout 424e641
JANK_IMGUI_SRC=/tmp/ji/src nix develop -c bb overlay:branch draw
```

`bb overlay:branch draw` copies the file and edits `bb.edn`; it does not run `bb quickdoc`.

The branch is local and uncommitted. `bb build:example e01` against
that clone compiles upstream's `e01_hello` with the change (verified).

## Before filing

- [ ] Re-check upstream issues/PRs and rebase on its current HEAD (`upstream.edn` `:base`).
- [ ] Decide with the maintainer whether to bring the headless harness.
- [ ] Open the PR yourself; nothing was pushed from this repository.
- [ ] Then set `:status :submitted` and add `:pr` in `ext/jank-imgui/upstream.edn`.

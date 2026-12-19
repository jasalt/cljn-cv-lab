# jank-imgui: OpenGL2 backend: textures and cross-thread `wake!`

Status: drafted 2026-12-19 in cljn-cv-lab (bead `cljn-cv-lab-qe8.9`); **not filed**.
Unit `:texture-wake` in `ext/jank-imgui/upstream.edn`. Suggested order: 6 of 6.
Upstream: [kylc/jank-imgui](https://github.com/kylc/jank-imgui), base `424e641`
(MPL-2.0, same as the overlay).

Duplicate check, 2026-12-19 (GitHub API, kylc/jank-imgui): 0 issues and 0 pull
requests in any state; HEAD is still the base commit `424e641`. Sibling
checkouts (`../commons/imgui-sys`, `../jankyard`) have no equivalent.

Depends on: Works with `imgui.draw/image` but does not require it.

## Suggested PR title

GLFW/OpenGL2 backend: texture helpers and wake!

## Suggested PR description

Four additions to `imgui.backend.glfw-opengl2`:

```clojure
(backend/wake!)                              ; from any thread: render a frame now
(def tex (backend/make-texture))             ; GL texture id (linear, clamped)
(backend/update-texture! tex address w h :bgr row-stride)   ; => GL error code, 0 = ok
(backend/delete-texture! tex)
```

`format` is one of `:rgba :rgb :bgr :bgra :gray`. `address` is the integer
address of the first pixel (valid only during the call); `row-stride` is the
row length in pixels, so a sub-image or padded buffer works. The id goes to
`imgui.draw/image` (or `ImGui::Image`).

Uploads reuse texture storage when the dimensions and internal format match.
The C++ side also keeps a pointer-taking `update_texture`, for native code that
already has a `void*`.

### Why

- `run` accepts `:idle-frame-rate`, so with no input it redraws only at that
  rate (it waits for an event for up to `1/rate` seconds). A worker thread that
  has new data cannot get it drawn sooner. `wake!` posts an empty GLFW event, so
  the wait ends and the next frame starts at once. Without it the choice is a
  high idle rate (wasteful) or visible latency.
- Showing an image (a camera frame, a plot rendered elsewhere) needs a GL
  texture, and the backend has the context and headers but no helpers.
- Native pointers would otherwise be passed through jank. `update-texture!`
  takes an integer address and does the cast inside C++ (jank has no
  `reinterpret_cast`).

### Compatibility

Additive: four new public vars and a `cpp/raw` block (GL_BGR, GL_BGRA, GL_UNPACK_ROW_LENGTH fallbacks, `make_texture`, `update_texture`, `update_texture_at`, `delete_texture`).

### Files

`src/imgui/backend/glfw_opengl2.jank`: 5 forms (about 75 lines).

## Tests

Upstream's only test (`test/imgui/main_test.jank`) is a failing FIXME
placeholder, so there is nothing to extend. The checks live in
`ext/jank-imgui/test/imgui_overlay/overlay_test.jank` (headless: a bare ImGui
context and simulated input, no GLFW or OpenGL; run with `bb test overlay-test`):
Not covered by the headless harness: it has no GL context. Checked in this
project with `ext/jank-imgui/examples/e04_overlay.jank` under Xvfb: the example
uploads a checker texture, draws it with `draw/image`, and a framebuffer capture
shows the expected colours (2048 px each); `wake!` is exercised by the
application, where the engine's worker calls it and frames arrive at 30 fps with
`:idle-frame-rate 10`. A PR should say so, or add a GL smoke example.

Before filing, decide whether to include a headless test at all. It needs
`ext/jank-imgui/test/imgui_overlay/harness.jank` (about 100 lines), which could
be a separate PR or dropped.

## Reproduce the patch

On a throwaway clone (never the sibling checkout):

```sh
git clone https://github.com/kylc/jank-imgui /tmp/ji && git -C /tmp/ji checkout 424e641
JANK_IMGUI_SRC=/tmp/ji/src nix develop -c bb overlay:branch texture-wake
```

All of it is printed for a manual paste (the backend file has no unique section).
Paste the printed `cpp/raw` block and the four functions at the end of the file.

The branch is local and uncommitted. `bb build:example e01` against
that clone compiles upstream's `e01_hello` with the change (not built: the example was not compiled with this unit).

## Before filing

- [ ] Re-check upstream issues/PRs and rebase on its current HEAD (`upstream.edn` `:base`).
- [ ] Decide with the maintainer whether to bring the headless harness.
- [ ] Open the PR yourself; nothing was pushed from this repository.
- [ ] Then set `:status :submitted` and add `:pr` in `ext/jank-imgui/upstream.edn`.

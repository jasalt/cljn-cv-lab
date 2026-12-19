# jank-imgui overlay

Generic additions to [kylc/jank-imgui](https://github.com/kylc/jank-imgui)
(MPL-2.0, see `LICENSE`) that this project needs and that are shaped to be
upstreamed by copying. Nothing here refers to the application, OpenCV or Qt.

Base: see `upstream.edn`. Rules and workflow:
`docs/adr/2026-12-19-jank-imgui-local-overlay.md`.

## Layout

| Path | Purpose |
|---|---|
| `src/imgui/draw.jank` | New namespace, copied to upstream unchanged |
| `src/imgui/staging/ui.jank` | Additions to `imgui.ui`, in upstream's section order |
| `src/imgui/staging/backend/glfw_opengl2.jank` | Additions to the OpenGL2 backend |
| `examples/e04_overlay.jank` | Demo of every unit (`;; unit: <name>` sections) |
| `test/imgui_overlay/` | Headless harness and tests |
| `upstream.edn` | Base commit and unit table |

Never add a file that also exists in upstream's `src/`: `bb overlay:check`
rejects it. Tag each staged form with `^{:upstream/unit :<unit>}` (or a
`;; unit: <unit>` line above a `cpp/raw` block).

## Usage

Require staged namespaces under their own alias, next to the upstream one:

```clojure
(:require [imgui.ui :as ui]
          [imgui.staging.ui :as uix]
          [imgui.draw :as draw]
          [imgui.backend.glfw-opengl2 :as backend]
          [imgui.staging.backend.glfw-opengl2 :as bx])
```

When a unit is merged upstream, change the alias target and delete the staged
forms. Call sites stay the same.

## Tasks

```sh
bb overlay:check            # shadowing, application references, unit tags
bb overlay:test             # check + headless tests + AOT build of e04
bb overlay:status           # unit table
bb overlay:branch <unit>    # local branch in $JANK_IMGUI_SRC/..; never commits or pushes
```

`overlay:branch` refuses a dirty work tree, replaces upstream vars a unit
lists under `:replaces` when their definitions do not call the original, and
pastes new forms at the end of their section. Everything else is printed for a
manual paste. Run it only when preparing a pull request.

Run the demo with `bb run e04` (or `bb run e04 --frames 60` to exit after 60
frames).

## Upstream drafts

Every unit has PR text in
`docs/upstream-issues/2026-12-19-jank-imgui-<unit>/README.md` (status
`:drafted`). Nothing has been submitted. The default `JANK_IMGUI_SRC` is the
read-only flake input, so prepare a patch in a throwaway clone:

```sh
git clone https://github.com/kylc/jank-imgui /tmp/ji
JANK_IMGUI_SRC=/tmp/ji/src nix develop -c bb overlay:branch <unit>
```

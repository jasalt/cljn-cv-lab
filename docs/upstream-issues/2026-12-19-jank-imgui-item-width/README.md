# jank-imgui: `imgui.ui/set-next-item-width`

Status: drafted 2026-12-19 in cljn-cv-lab (bead `cljn-cv-lab-qe8.9`); **not filed**.
Unit `:item-width` in `ext/jank-imgui/upstream.edn`. Suggested order: 1 of 6.
Upstream: [kylc/jank-imgui](https://github.com/kylc/jank-imgui), base `424e641`
(MPL-2.0, same as the overlay).

Duplicate check, 2026-12-19 (GitHub API, kylc/jank-imgui): 0 issues and 0 pull
requests in any state; HEAD is still the base commit `424e641`. Sibling
checkouts (`../commons/imgui-sys`, `../jankyard`) have no equivalent.

Depends on: None.

## Suggested PR title

Add set-next-item-width

## Suggested PR description

Adds a one-line wrapper for `ImGui::SetNextItemWidth`.

```clojure
(ui/set-next-item-width 200)   ; the next item is 200 px wide
(ui/set-next-item-width -40)   ; negative: relative to the right edge
(ui/set-next-item-width -1)    ; fill the available width
```

### Why

Sliders, inputs and combos are as wide as ImGui's default (about 65% of the
window). Layouts with a label to the left or a fixed-width side panel need to
size them. Today a caller has to write `(cpp/ImGui.SetNextItemWidth (float w))`
and know about the `float` cast.

### Compatibility

Additive: one new public var. Nothing existing changes.

### Files

`src/imgui/ui.jank`: 1 form, 6 lines, under the layout section.

## Tests

Upstream's only test (`test/imgui/main_test.jank`) is a failing FIXME
placeholder, so there is nothing to extend. The checks live in
`ext/jank-imgui/test/imgui_overlay/overlay_test.jank` (headless: a bare ImGui
context and simulated input, no GLFW or OpenGL; run with `bb test overlay-test`):

- `set-next-item-width sizes the next item`: a 60 px and a 200 px request place the item centre at different x.

Before filing, decide whether to include a headless test at all. It needs
`ext/jank-imgui/test/imgui_overlay/harness.jank` (about 100 lines), which could
be a separate PR or dropped.

## Reproduce the patch

On a throwaway clone (never the sibling checkout):

```sh
git clone https://github.com/kylc/jank-imgui /tmp/ji && git -C /tmp/ji checkout 424e641
JANK_IMGUI_SRC=/tmp/ji/src nix develop -c bb overlay:branch item-width
```

The branch is local and uncommitted. `bb build:example e01` against
that clone compiles upstream's `e01_hello` with the change (verified).

## Before filing

- [ ] Re-check upstream issues/PRs and rebase on its current HEAD (`upstream.edn` `:base`).
- [ ] Decide with the maintainer whether to bring the headless harness.
- [ ] Open the PR yourself; nothing was pushed from this repository.
- [ ] Then set `:status :submitted` and add `:pr` in `ext/jank-imgui/upstream.edn`.

# jank-imgui: `imgui.ui/combo` over `{:text :value}` items

Status: drafted 2026-12-19 in cljn-cv-lab (bead `cljn-cv-lab-qe8.9`); **not filed**.
Unit `:combo` in `ext/jank-imgui/upstream.edn`. Suggested order: 3 of 6.
Upstream: [kylc/jank-imgui](https://github.com/kylc/jank-imgui), base `424e641`
(MPL-2.0, same as the overlay).

Duplicate check, 2026-12-19 (GitHub API, kylc/jank-imgui): 0 issues and 0 pull
requests in any state; HEAD is still the base commit `424e641`. Sibling
checkouts (`../commons/imgui-sys`, `../jankyard`) have no equivalent.

Depends on: uses upstream's `with-combo`. In this project the staged version calls `cpp/ImGui.PushID`/`PopID`/`Selectable` directly, so the form pastes without the `ui/` alias.

## Suggested PR title

Add combo over items with values

## Suggested PR description

```clojure
(ui/combo {:label "mode"
           :items [{:text "Fast" :value :fast} {:text "Precise" :value :precise}]
           :value current
           :on-change #(reset! mode %)})   ; called once with the picked :value
;; => the current :value
```

The preview shows the text of the item whose `:value` equals `value` (empty for
an unknown value). Each selectable gets its own ID, so equal texts are fine.

### Why

Upstream has `with-combo` (the raw begin/end scope) and `selectable`, but a
combo from a list of choices is the common case and needs the same ten lines
each time: preview lookup, per-item `PushID`, `selectable`, remembering the pick.
Values can be any Clojure value (keywords here), not just indices or strings.

### Compatibility

Additive: one new public var `combo`. `with-combo` is unchanged.

### Files

`src/imgui/ui.jank`: 1 form, 19 lines, under the combo section.

## Tests

Upstream's only test (`test/imgui/main_test.jank`) is a failing FIXME
placeholder, so there is nothing to extend. The checks live in
`ext/jank-imgui/test/imgui_overlay/overlay_test.jank` (headless: a bare ImGui
context and simulated input, no GLFW or OpenGL; run with `bb test overlay-test`):

- `combo returns the current value`, `combo with an unknown value is allowed`.
- `combo on-change fires once with the picked value` (simulated click on the entry).

Before filing, decide whether to include a headless test at all. It needs
`ext/jank-imgui/test/imgui_overlay/harness.jank` (about 100 lines), which could
be a separate PR or dropped.

## Reproduce the patch

On a throwaway clone (never the sibling checkout):

```sh
git clone https://github.com/kylc/jank-imgui /tmp/ji && git -C /tmp/ji checkout 424e641
JANK_IMGUI_SRC=/tmp/ji/src nix develop -c bb overlay:branch combo
```

The branch is local and uncommitted. `bb build:example e01` against
that clone compiles upstream's `e01_hello` with the change (verified).

## Before filing

- [ ] Re-check upstream issues/PRs and rebase on its current HEAD (`upstream.edn` `:base`).
- [ ] Decide with the maintainer whether to bring the headless harness.
- [ ] Open the PR yourself; nothing was pushed from this repository.
- [ ] Then set `:status :submitted` and add `:pr` in `ext/jank-imgui/upstream.edn`.

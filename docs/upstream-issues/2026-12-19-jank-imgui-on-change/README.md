# jank-imgui: Optional `:on-change` callbacks; `slider-int`, `slider-float`

Status: drafted 2026-12-19 in cljn-cv-lab (bead `cljn-cv-lab-qe8.9`); **not filed**.
Unit `:on-change` in `ext/jank-imgui/upstream.edn`. Suggested order: 4 of 6.
Upstream: [kylc/jank-imgui](https://github.com/kylc/jank-imgui), base `424e641`
(MPL-2.0, same as the overlay).

Duplicate check, 2026-12-19 (GitHub API, kylc/jank-imgui): 0 issues and 0 pull
requests in any state; HEAD is still the base commit `424e641`. Sibling
checkouts (`../commons/imgui-sys`, `../jankyard`) have no equivalent.

Depends on: None. Largest of the UI units; consider splitting the sliders from the callbacks if the maintainer prefers smaller PRs.

## Suggested PR title

Add :on-change to inputs; add slider-int and slider-float

## Suggested PR description

Immediate-mode widgets return the current value every frame; to react to a
change callers compare it with the old value themselves. This adds an optional
`:on-change` to the existing widgets and two new sliders:

```clojure
(ui/checkbox     {:label "on" :checked? on? :on-change #(swap! s assoc :on? %)})
(ui/radio-button {:label "a" :active? a? :on-change #(reset! pick :a)})
(ui/slider-int   {:label "k" :value k :min 1 :max 31 :on-change #(swap! s assoc :k %)})
(ui/slider-float {:label "r" :value r :min 0.0 :max 1.0 :format "%.2f" :on-change ...})
(ui/input-text   {:label "name" :text t :on-change #(reset! name %)})
(ui/input-text-multiline {...same...})
```

`on-change` is called once, in the frame the value changed, with the new value
(none for `radio-button`). Every widget still returns its value.

### Why

Keeping state in an atom that other code also changes (a REPL, a worker) is
the normal way to build an ImGui app in Clojure, and `:on-change` removes the
`let` / `not=` / `when` around each widget. The sliders are new because
upstream's "regular sliders" section is empty. The C++ shims take the value by
copy and return the edited value, so no pointer crosses into jank.

### Compatibility

Backward compatible: `checkbox` and `radio-button` accept the same maps and
return the same values (checked against upstream's behaviour); `:on-change` is
optional. `input-text` and `input-text-multiline` keep their 2-arity form
`(input-text label text)` and gain an attrs-map arity. New vars: `slider-int`,
`slider-float`, plus a C++ shim block.

### Files

`src/imgui/ui.jank`: replaces 4 forms, adds 3 and one `cpp/raw` block (52 insertions, 5 deletions).

## Tests

Upstream's only test (`test/imgui/main_test.jank`) is a failing FIXME
placeholder, so there is nothing to extend. The checks live in
`ext/jank-imgui/test/imgui_overlay/overlay_test.jank` (headless: a bare ImGui
context and simulated input, no GLFW or OpenGL; run with `bb test overlay-test`):

- `checkbox returns the value, as upstream`, `radio-button returns active?, as upstream`, `input-text 2-arity as upstream`.
- `checkbox on-change fires once with the new value`, `checkbox keeps returning its argument`, `radio-button on-change fires once`.
- `slider-int returns the value unchanged without input`, `slider-int on-change fires on drag`, `slider-int stays in range`, `slider-float on-change fires with floats`.
- `input-text on-change silent without edits`.

Before filing, decide whether to include a headless test at all. It needs
`ext/jank-imgui/test/imgui_overlay/harness.jank` (about 100 lines), which could
be a separate PR or dropped.

## Reproduce the patch

On a throwaway clone (never the sibling checkout):

```sh
git clone https://github.com/kylc/jank-imgui /tmp/ji && git -C /tmp/ji checkout 424e641
JANK_IMGUI_SRC=/tmp/ji/src nix develop -c bb overlay:branch on-change
```

`input-text` and `input-text-multiline` are printed for a manual paste, because they
replace upstream forms that have `TODO(jank)` comments and call the shim in the
same section; the tool does not touch them.

The branch is local and uncommitted. `bb build:example e01` against
that clone compiles upstream's `e01_hello` with the change (built with the auto-pasted part; the two manual forms were not applied).

## Before filing

- [ ] Re-check upstream issues/PRs and rebase on its current HEAD (`upstream.edn` `:base`).
- [ ] Decide with the maintainer whether to bring the headless harness.
- [ ] Open the PR yourself; nothing was pushed from this repository.
- [ ] Then set `:status :submitted` and add `:pr` in `ext/jank-imgui/upstream.edn`.

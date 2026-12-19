# jank-imgui: `with-id` and `with-disabled` scopes

Status: drafted 2026-12-19 in cljn-cv-lab (bead `cljn-cv-lab-qe8.9`); **not filed**.
Unit `:scopes` in `ext/jank-imgui/upstream.edn`. Suggested order: 2 of 6.
Upstream: [kylc/jank-imgui](https://github.com/kylc/jank-imgui), base `424e641`
(MPL-2.0, same as the overlay).

Duplicate check, 2026-12-19 (GitHub API, kylc/jank-imgui): 0 issues and 0 pull
requests in any state; HEAD is still the base commit `424e641`. Sibling
checkouts (`../commons/imgui-sys`, `../jankyard`) have no equivalent. The existing `push-id`/`pop-id` stay as they are.

Depends on: None. (`with-id` calls the existing `push-id`/`pop-id`.)

## Suggested PR title

Add with-id and with-disabled scope macros

## Suggested PR description

```clojure
(ui/with-id (:id step)                 ; push-id ... pop-id, even if the body throws
  (ui/checkbox ...)
  (ui/button ...))

(ui/with-disabled (not on?)            ; begin-disabled ... end-disabled
  (ui/slider-int ...))
```

Also adds the plain `begin-disabled` and `end-disabled` functions the macro uses
(`ImGui::BeginDisabled` / `EndDisabled`).

### Why

Repeated widgets (one row per list item) need unique IDs, and `push-id` /
`pop-id` pairs must stay balanced. An exception in the body that skips `pop-id`
leaves ImGui's ID stack unbalanced and asserts or corrupts the rest of the frame.
Upstream's own scopes are not exception-safe either: `with-scope` pops after the
body without `try`/`finally`, and `with-window` calls `end` after the body the
same way. This PR does not change them; it adds scopes for IDs and disabling that
unwind on exceptions. A follow-up could do the same for `with-window`,
`with-child` and `with-scope`.

### Compatibility

Additive: four new public vars (`begin-disabled`, `end-disabled`, `with-id`, `with-disabled`).

### Files

`src/imgui/ui.jank`: 4 forms, 28 lines, under the scoped IDs/styles section.

## Tests

Upstream's only test (`test/imgui/main_test.jank`) is a failing FIXME
placeholder, so there is nothing to extend. The checks live in
`ext/jank-imgui/test/imgui_overlay/overlay_test.jank` (headless: a bare ImGui
context and simulated input, no GLFW or OpenGL; run with `bb test overlay-test`):

- `with-id pushes`, `with-id pops`, `with-id returns the body value`, `with-id pops when the body throws` (ID stack depth read from the context).
- `with-disabled pushes`, `with-disabled pops`, `with-disabled pops when the body throws` (disabled stack depth).

Before filing, decide whether to include a headless test at all. It needs
`ext/jank-imgui/test/imgui_overlay/harness.jank` (about 100 lines), which could
be a separate PR or dropped.

## Reproduce the patch

On a throwaway clone (never the sibling checkout):

```sh
git clone https://github.com/kylc/jank-imgui /tmp/ji && git -C /tmp/ji checkout 424e641
JANK_IMGUI_SRC=/tmp/ji/src nix develop -c bb overlay:branch scopes
```

The branch is local and uncommitted. `bb build:example e01` against
that clone compiles upstream's `e01_hello` with the change (verified).

## Before filing

- [ ] Re-check upstream issues/PRs and rebase on its current HEAD (`upstream.edn` `:base`).
- [ ] Decide with the maintainer whether to bring the headless harness.
- [ ] Open the PR yourself; nothing was pushed from this repository.
- [ ] Then set `:status :submitted` and add `:pr` in `ext/jank-imgui/upstream.edn`.

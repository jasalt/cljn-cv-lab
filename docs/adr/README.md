# Architecture decision records

These ADRs are written for an implementer agent. They are accepted, and none
of them has been implemented yet. Code sketches in them have **not been
compiled**: treat API spellings as close but unverified, and record
anything that turns out different in the ADR's "Implementation notes"
section when you finish a step.

| ADR | Decision |
|---|---|
| [2026-12-19-gui-shells-and-shared-core](2026-12-19-gui-shells-and-shared-core.md) | Umbrella: one toolkit-free core, two thin shells (Qt retained, ImGui immediate), same UI design |
| [2026-12-19-toolkit-free-native-layer](2026-12-19-toolkit-free-native-layer.md) | `libcvlab.so` and the Mat handle have no Qt; QImage code moves to `libcvlab_qt.so` |
| [2026-12-19-frame-engine](2026-12-19-frame-engine.md) | `cvlab.engine`: sources, worker, latest-frame slot, fps, snapshot, with a `notify!` hook as the only UI contact |
| [2026-12-19-shared-view-model-scene-and-layout](2026-12-19-shared-view-model-scene-and-layout.md) | Pure data that both shells render: status text, frame scene (display list), panel model, layout constants |
| [2026-12-19-qt-retained-shell](2026-12-19-qt-retained-shell.md) | Today's Qt app moved to `cvlab.qt.*` on top of the core |
| [2026-12-19-imgui-immediate-shell](2026-12-19-imgui-immediate-shell.md) | `cvlab.imgui.*` on jank-imgui (GLFW + OpenGL2) |
| [2026-12-19-jank-imgui-local-overlay](2026-12-19-jank-imgui-local-overlay.md) | jank-imgui additions kept project-local in `ext/jank-imgui/`, shaped for upstream PRs |
| [2026-12-19-babashka-build-and-tasks](2026-12-19-babashka-build-and-tasks.md) | All scripts become `bb` tasks: native libs, ImGui deps, build/run/dev/test/bench, overlay checks |

## Implementation order

Each step must leave `bb test qt` green (until step 1 lands, the bash
`./run-tests` stands in for it). Each step has a bead under the epic
`cljn-cv-lab-qe8`: step N is `cljn-cv-lab-qe8.<N+1>`, and each bead is blocked by
the previous one. Claim the bead with `bd update <id> --claim`, and close it
with the validation output in the close reason.

0. **bb tasks with today's behaviour** (babashka ADR, phase 1). Port
   `scripts/env.sh`, `build.sh`, `run`, `dev`, `run-tests`, `run-bench` and
   `fetch-fixtures.sh` to `bb`. The source tree doesn't change. Delete the bash
   scripts once `bb test qt` passes.
1. **Toolkit-free native layer.** Split `native/`, make `mat_handle.hpp`
   self-contained, add `cv/live-count`. The Qt tests stay green.
2. **Core namespaces.** Add `cvlab.engine`, `cvlab.scene`,
   `cvlab.view-model`, `cvlab.layout` and `cvlab.cli`. Move the Qt app to
   `cvlab.qt.*`. Add the core tests and `bb test core` (no cljn-qt on the
   module path).
3. **Boundary check.** Add `bb check:boundary` and make `bb test` run it.
4. **ImGui deps.** Add the Nix shell packages, `bb imgui:deps` and the imgui
   build flags. Prove it with jank-imgui's `e01_hello` built through `bb`.
5. **Overlay.** Add `ext/jank-imgui/` with `upstream.edn`, the staged units,
   `bb overlay:check` and `bb overlay:test`.
6. **ImGui shell.** Add `cvlab.imgui.*` and its headless tests, `bb dev imgui`
   and `bb run imgui.main`.
7. **Docs.** Update the README (layout, running both shells, the paradigm
   comparison table) and `examples/repl_demo.jank`. Add one screenshot per
   shell.
8. **Upstream drafts.** For each overlay unit, run
   `bb overlay:branch <unit>` and draft its PR under
   `docs/upstream-issues/<date>-jank-imgui-<slug>/`. Don't push or open
   anything without the user's approval.

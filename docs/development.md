# Development

See [setup](setup.md) for the `bb` tasks and [the REPL section](lab.md#from-the-repl)
for live editing.

## Command-line tools

| Command | What it does |
|---|---|
| `bb run bench 400` | Mat against QImage handles ([results](architecture.md#mat-handles-and-a-benchmark)) |
| `bb run replay.main …` | Replay one recording through a camera's detector and tracker ([usage](traffic.md#replay)) |
| `bb run traffic-bench <fnn.ts> <ann.ts> [frames]` | Detector cost and object counts by input width |
| `bb run coreml-bench <video> [frames] [model …]` | Core ML models, alone and in parallel |
| `bb run processor-bench traffic.edn fnn <video> [frames] [record]` | Whole per-frame analysis |
| `bb run tracker-bench traffic.edn fnn <out.edn> [frames]` | Tracker alone, on recorded observations |
| `bb run sync-bench traffic.edn <recording-dir> [seconds] [nth-frame]` | Feed alignment on a recorded pair |
| `bb run i420-bench <video>` | Cost of the playout buffer's 4:2:0 packing |
| `bb run playout-bench <arrivals.edn> <delay-ms> …` | Playout buffer on a logged arrival file |

## Small examples

`bb run windows-demo` needs no camera or model: tabs plus a second window that
share one list of clicked points.

![windows-demo](img/windows-demo.png)

`bb run e01` and `bb run e04` are ImGui examples (Linux): upstream's hello and
this project's overlay additions.

## Notes

- Don't name a namespace `cvlab.cv`: it becomes the C++ namespace `cvlab::cv`
  and hides `::cv::Mat` in generated code. The JIT tolerates it, AOT doesn't.
- `bb build <target>` uses a module cache per target (`target/_cache/<name>`). A
  shared cache made the second target's build fail in the JIT linker while
  it loaded `cljn_qt/resource.o`.
- No camera in the sandbox. Tests cover the camera path only as the
  "camera not available" error.
- `target/qt.main` (from `bb run qt.main`) is the AOT binary. It links `libcvlab.so`
  from the same directory, so run it through `bb run` (which sets
  `LD_LIBRARY_PATH`) or set that yourself. It stays up until the window is
  closed; offscreen it runs until killed.
- Not measured: startup time to first frame, or a comparison with an
  equivalent Python/PySide script (plan open question 3). `bb bench` covers
  per-frame cost only.
- Face detection finds OpenCV's cascades through `$CVLAB_CASCADES` (set by the
  flake), else through the directory baked into `libcvlab.so` at build time, so
  `target/qt.main` and `target/imgui.main` also work outside `nix develop` as
  long as that OpenCV is still in the Nix store. `bb test` runs with the
  variable empty to cover this.
- `bb test core` runs pipeline, engine, scene and view-model tests without
  either toolkit. `bb test qt` runs spike, panel, window, canvas and detect
  offscreen. `bb test imgui` runs the ImGui panel, canvas and window tests
  headless (a bare ImGui context, no GLFW or OpenGL). The benchmark is separate.
- `bb dev imgui` sets `GALLIUM_DRIVER=softpipe`: Mesa's llvmpipe loads a second
  LLVM into the JIT process and crashes it. AOT binaries are not affected.
- The ImGui shell opens a GLFW window, so it needs a display with OpenGL; under
  Xvfb the flake sets up Mesa (`CVLAB_MESA_LIB`).

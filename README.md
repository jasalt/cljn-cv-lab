# cljn-cv-lab

An OpenCV desktop demo in ClojureNative (jank) with two interchangeable GUI
shells over one shared core: retained-mode Qt
([cljn-qt](https://github.com/jasalt/cljn-qt)) and immediate-mode Dear ImGui
([jank-imgui](https://github.com/kylc/jank-imgui)). See the
[architecture decisions](docs/adr/README.md) or the
[historical design sketch](docs/history/2026-12-18-plan.md).

A window shows the test pattern, a camera, a video file or a YouTube video /
livestream. A worker thread
(`cvlab.engine` future) grabs each frame and runs it through the pipeline; the
UI thread only shows the newest frame, so a slow pipeline lowers the frame rate
without freezing the window. The pipeline is an atom of step maps, shown in a
side panel (sliders, toggles, add/remove) that is a view of that atom. The
Snapshot button saves the frame on screen as a PNG in `snapshots/`.


Example Youtube livestream video analysis from Japan (https://www.youtube.com/watch?v=5B4LmH4JbnY): 

https://github.com/user-attachments/assets/9deae54a-1dc1-4ade-b374-be023b270652


| Qt (retained) | ImGui (immediate) |
|---|---|
| ![Qt shell](docs/img/qt.png) | ![ImGui shell](docs/img/imgui.png) |

(Real windows under Xvfb, test pattern through gray, blur, canny. Same content,
order, labels and behaviour; the widgets look like their toolkit.)

## Layout

```
                  cljn-cv-lab/
                   ├─ native/cvlab/cvlab.{hpp,cpp}  # OpenCV only -> target/libcvlab.so
                   ├─ native/cvlab/qt_bridge.cpp    # Qt image bridge -> target/libcvlab_qt.so
                   ├─ native/cvlab/mat_handle.hpp   # convert<cv::Mat> resource handle
                   │  shared core: no Qt, no ImGui (bb check:boundary)
                   ├─ src/cvlab/vision.jank         # sources + ops on Mat handles, ex-info errors
                   ├─ src/cvlab/pipeline.jank       # pipeline atom, defmulti steps, run-pipeline
                   ├─ src/cvlab/engine.jank         # frame worker, latest frame, snapshots
                   ├─ src/cvlab/{scene,layout,cli,view_model}.jank  # scene data, sizes, options, UI data
                   │  shells: one per toolkit, same design
                   ├─ src/cvlab/qt/                 # retained: main, panel, canvas, image
                   ├─ src/cvlab/imgui/              # immediate: main, panel, canvas, texture
                   │  jank-imgui additions (project-local, upstreamable)
                   ├─ ext/jank-imgui/               # overlay units, harness, upstream.edn
                   ├─ bench/cvlab/bench.jank        # bb bench: Mat vs QImage handles
                   ├─ test/cvlab/**                 # offscreen / headless, no camera needed
                   ├─ docs/adr/                     # architecture decisions
                   └─ bb.edn, bb/                   # tasks and build logic (Babashka only)
```

Only `opencv2/core.hpp` (for `cv::Mat`) is visible to ClojureNative; imgproc
and videoio stay inside `libcvlab.so`, so the JIT parses little OpenCV.

## Running

On Linux (x86-64) and macOS (Apple Silicon), use Nix with `nix-command` and
`flakes` enabled. The flake pins Dear ImGui from GitHub and expects sibling
checkouts for the rest (the pinned revisions carry the macOS fixes):

| Input | Source | Revision |
|---|---|---|
| `jank` | ../clojurenative, branch `llm-macos-fixes` (with submodules) | `8b6e309` |
| `cljn-qt` | ../cljn-qt | `9a392e9` |
| `jank-imgui` | ../jank-imgui | `424e641` |
| `imgui` | ocornut/imgui (Dear ImGui) | `d15966f` |

macOS status: the `core` and `qt` suites pass offscreen (aarch64-darwin,
OpenCV 4.13, Qt 6.12), including the AOT `qt.main` binary. The `imgui`
flavour needs a `gl` pkg-config entry, which macOS does not provide
(OpenGL comes as a framework); it remains Linux-only for now.

Inside the [nono](https://nono.sh) sandbox on macOS, `bb` needs
`security.ipc_mode: "full"` (allows POSIX semaphores for GraalVM native-image
binaries). Drawing a Qt window on the display also needs the unsafe seatbelt
rule `(allow iokit-open (iokit-user-client-class "IOSurfaceRootUserClient"))`,
or startup fails with a `qt.qpa.backingstore.iosurface: Failed to lock
QIOSurfaceGraphicsBuffer ... -536870206` error; GPU access is optional. See
[the cljn-qt profile](https://github.com/jasalt/cljn-qt#running-under-nono-on-macos)
for the profile and launch command.

`nix develop` provides Babashka and the compiler, and sets `CLJN_QT_SRC`,
`JANK_IMGUI_SRC` and `CVLAB_IMGUI_SRC` to the pinned sources in the Nix store.
The shell follows ClojureNative's nixpkgs revision for Qt, OpenCV and Mesa.
### Shibuya traffic demo (Qt)

```sh
nix develop -c bb run traffic.main              # two synthetic sources, no network
nix develop -c bb models                        # fetch YOLOv4-tiny
nix develop -c bb run traffic.main traffic.edn  # two YouTube feeds; requires yt-dlp
```

This is a separate executable from `qt.main`. The starter config shows local
tracks and counts with broadcast-logo masks. The FNN gate spans the far-left
crosswalk; positive means entering the intersection. [Night replay results](docs/measurements/fnn-night-cycle.md)
show missed trucks and cars, and cars classified as people. ANN's zone is provisional;
fusion stays off until you provide reference images and matching road landmarks. See the [dual-camera plan](docs/dual-camera-plan.md) for calibration,
alignment and field-validation requirements.

To record both feeds at once for measurement (needs yt-dlp and ffmpeg), run
`bb record traffic.edn 360`. It writes `fnn.ts` and `ann.ts`, plus `.edn`
files with wall-clock start and stop, resolution and media start, under
`target/recordings/<timestamp>/`. Recordings stay local. Check both scenes
before annotating: ANN sometimes loops a standby montage including old
Shibuya footage. Reject clips showing `次のライブ配信までお待ちください`
(“Please wait for the next live broadcast”). To review a six-minute clip:

```sh
ffmpeg -i ann.ts -vf 'fps=1/20,scale=320:-1,tile=4x5' -frames:v 1 ann-review.jpg
```

For development without the live feeds, `bb traffic:day` opens the window on
the longest recording started between 07:00 and 16:30 Tokyo time, with
detection, tracking, history, overlay and fusion on. `bb traffic:day <dir>`
uses any other recording. It generates `target/traffic-day.edn` from
`traffic.edn` on every run, with the Core ML detector if its package is in the
models directory. In any config, `:analysis #{:detect :track ...}` sets the
steps on at start. Both files play on one clock and loop together
(`:paced? true :loop-ms n` in a `:file` source); a slow detector drops frames.

**ANN offset.** One signed number lines the feeds up: positive when ANN
arrives later than FNN, negative when earlier, 0 for none. The slider and box
on the Live page and the box on the Pairs page set the same value (up to 30 s
either way). Fusion shifts ANN's timestamps by it, and *Align pictures* holds
the earlier feed back in its playout buffer, live or recorded. A longer hold
freezes that picture until the buffer has filled, and costs about 42 MB per
second at 720p. The graph under the slider shows how well each offset fits the
traffic. With *Estimate from traffic*, the pictures follow fusion's lock.

To replay a recording through one camera's detector, masks and tracker, run
`bb run replay.main traffic.edn fnn target/recordings/<timestamp>/fnn.ts out.edn 3`.
It processes every third frame and stamps each one with media time, not CPU
speed. It writes one EDN observation per line and prints the counts.
`bb run replay.main traffic.edn fnn out.edn` recomputes the counts from that
file without video or a detector. `test/fixtures/fnn-night-60.edn` is a small committed example.

### YouTube source

Pick *Youtube video / livestream* in the source combo, paste a URL into the
bar beside it, and press Open (or Enter). The system `yt-dlp` resolves the
page URL to a media URL (video only, max 720p), which OpenCV's FFmpeg backend plays.
yt-dlp is not pinned in the flake on purpose: YouTube changes often, so keep
it updated separately (`dnf install yt-dlp`, `pipx upgrade yt-dlp` or
`yt-dlp -U`). Set `CVLAB_YT_DLP=/path/to/yt-dlp` to use another copy. Media
URLs expire after some hours; when a stream stops, press Open again.
yt-dlp is killed after 30 s (`CVLAB_YT_DLP_TIMEOUT_MS`); FFmpeg opens time out
after 15 s and reads after 10 s.

Run `bb` tasks inside the shell, or use `nix develop -c` for one command:

```sh
nix develop -c bb dev qt             # Qt: JIT + nREPL (.nrepl-port), test pattern
nix develop -c bb dev imgui          # ImGui: the same, shell on the main thread
nix develop -c bb dev qt --camera 0  # or --file clip.avi (loops); same for imgui
nix develop -c bb dev qt --youtube 'https://www.youtube.com/watch?v=dfVK7ld38Ys'
nix develop -c bb run qt.main        # AOT binary target/qt.main (no nREPL)
nix develop -c bb run imgui.main     # AOT binary target/imgui.main
nix develop -c bb release             # macOS standalone .app + zip in release/
nix develop -c bb test               # all tests (or core / qt / imgui / names)
nix develop -c bb check:boundary     # toolkit isolation; runs first in bb test
nix develop -c bb test:bb            # build tooling tests
nix develop -c bb overlay:test       # jank-imgui overlay checks and tests
nix develop -c bb bench 100          # AOT benchmark
```

If startup on KDE Plasma fails with `union.general: Requested style "breeze" from plugin "css" but the plugin could not be found!`, try run with built-in QT style `nix develop -c env QT_STYLE_OVERRIDE=Fusion bb run qt.main`.

Set `CVLAB_JOBS=2` (or another positive integer) to build test targets in
parallel. The default is one compiler job to limit memory use; tests run
sequentially regardless of the build limit.

To use a local checkout of cljn-qt or jank-imgui, set `CLJN_QT_SRC` or
`JANK_IMGUI_SRC` to its `src` directory before `nix develop`; the shell keeps
values that are already set. To work on the compiler locally, use a checkout
with initialized submodules:

```sh
nix develop --override-input jank 'git+file:../clojurenative?submodules=1' --no-write-lock-file
```

This leaves `flake.lock` unchanged. Run `bb clean` when switching compilers
to avoid reusing old AOT binaries.

### NixOS workaround: ImGui fails to get an EGL display

On NixOS with Wayland and Mesa, if `bb run imgui.main` reports
`EGL: Failed to get EGL display: Success` and segfaults, try the flake's
Mesa driver for this launch only:

```bash
nix develop -c bash -c '
  export __EGL_VENDOR_LIBRARY_FILENAMES="$CVLAB_MESA_LIB/../share/glvnd/egl_vendor.d/50_mesa.json"
  bb run imgui.main
'
```

GLVND normally reads the host's EGL vendor manifest under
`/run/opengl-driver/share/glvnd/egl_vendor.d/`. Its absolute driver path
bypasses `LD_LIBRARY_PATH`. On the affected machine, host Mesa 26.2.4's
`libgallium` required `GLIBC_2.43`, but the application had loaded `libm.so.6`
from glibc 2.42. Selecting the flake's Mesa 26.2.2 manifest avoids that
mismatch. To check for this failure, run `nix develop -c env LD_DEBUG=versions bb run imgui.main 2>&1 | grep 'version lookup error'`.

The pinned `jank-imgui` backend continues after window creation fails,
leading to the swap-interval error and crash. The separate `GLFW library is
not initialized` warning can still appear on a successful launch: the engine
can post a wake-up before GLFW starts.

### ImGui dependency and upstream example

jank-imgui and Dear ImGui come from the flake inputs. `bb imgui:deps` builds
Dear ImGui and its GLFW/OpenGL2 backends into `target/deps/imgui`.

```sh
nix develop -c bb imgui:deps         # build pinned Dear ImGui + GLFW/OpenGL2 backends
nix develop -c bb build:example e01  # AOT compile upstream's e01_hello.jank
nix develop -c bb run e01            # launch the example, building if stale
```

`bb clean` keeps the dependency build. Launching requires a display with
OpenGL support.

### From the REPL (`bb dev qt`, `bb dev imgui`)

See `examples/repl_demo.jank` for a tour; the pipeline and engine forms are the
same in both shells. In short:

```clojure
(in-ns 'cvlab.engine)
(require '[cvlab.pipeline :as p])
(swap! p/pipeline assoc-in [1 :k] 15)  ; the next frame and the panel follow
(p/add-step! :threshold)
(p/set-step! :gray (fn [img _] ...))   ; redefine a step (defmethod doesn't work over nREPL)
(start! {:kind :file :path "target/window-test.avi"})
@state                                 ; {:worker :spec :frames :fps :proc-ms :error}
```

Call `(snapshot!)` directly from either REPL. It saves the displayed frame
and returns the path; widget access still needs the shell's UI thread.

`process` runs on the worker thread (don't touch widgets in it). It gets a
frame handle and returns one. If it returns a new handle,
the loop releases the input. Release any intermediates yourself, as above:
frames are about 1 MB each and the finalizer runs too late at 30 fps.

## Retained and immediate, side by side

The shells share `cvlab.engine`, `cvlab.pipeline`, `cvlab.scene`,
`cvlab.layout` and `cvlab.view-model`; only the toolkit code differs.
[ADR](docs/adr/2026-12-19-gui-shells-and-shared-core.md) has the reasoning.

| Concern | Qt shell (retained) | ImGui shell (immediate) |
|---|---|---|
| New frame from the worker | `notify!` → `qt/later!` → `engine/take-latest!` → `canvas/update!` ([`qt/main`](src/cvlab/qt/main.jank) `refresh!`) | `notify!` → `backend/wake!`; each frame starts with `(engine/take-latest!)` ([`imgui/main`](src/cvlab/imgui/main.jank) `root`) |
| Status line | `add-watch` on `engine/state` → `qt/set! :text` (`status-changed!`) | `(ui/text (vm/status-text …))` every frame |
| Panel | `ui/mount!` with `:watch [p/pipeline]`, keyed nodes, memoized handlers ([`qt/panel`](src/cvlab/qt/panel.jank)) | `doseq` over `(vm/panel-model …)`, `:on-change` fires in the same call ([`imgui/panel`](src/cvlab/imgui/panel.jank)) |
| Image display | zero-copy `QImage` view over the Mat buffer ([`qt/canvas`](src/cvlab/qt/canvas.jank)) | upload to one GL texture per new frame, then draw-list `image` ([`imgui/texture`](src/cvlab/imgui/texture.jank), [`imgui/canvas`](src/cvlab/imgui/canvas.jank)) |
| REPL `swap!` on the pipeline | reaches widgets through the watch | visible on the next frame, no wiring |
| Widget identity | object names / keys (`step-<k>-on`) | ID stack (`with-id k`) |
| State only the UI holds | widget properties (combo index, slider positions) | none: the add combo's choice is a shell atom |
| Threading from the REPL | `qt/gui` | `main/ui!` (runs at the start of the next frame) |
| Tests | offscreen widgets, `QWidget::grab` | bare ImGui context, simulated input, draw-list vertex counts |

jank-imgui lacks some things this app needs (`:on-change`, scoped ids, combo
over items, draw-list primitives, textures, cross-thread wake-up). They live in
[`ext/jank-imgui/`](ext/jank-imgui/README.md) as additive, upstreamable units
and are not submitted upstream yet.

## Overlays, face and road-user detection

![face overlay](docs/img/faces.png)

Both canvases draw one scene (`cvlab.scene`): a command list with `:image`,
`:polyline` and `:text`. The Qt view is `cvlab.qt.canvas`, a paint widget (see
`docs/paint-image.md`); the ImGui view is `cvlab.imgui.canvas` on the window
draw list. One command list draws the frame and the overlays; `cvlab.scene/fit` maps frame pixels to widget pixels. Pipeline ops
can `annotate`: the `:faces` op runs a Haar cascade (`cvlab.vision/detect-faces`,
inside `libcvlab.so`, on a copy shrunk to 320 px) and returns rects as plain
maps, which the window turns into boxes and labels. It is off by default and is
first in the list, so it looks at the unfiltered frame. Tick it in the panel.
`bb fixtures` downloads `lena.jpg` for `detect-test`; offline,
that part is skipped.

### Road users: people and vehicles

The `:objects` op ("road users" in the panel) is the alternative to face
detection for street scenes. It runs COCO YOLOv4-tiny through OpenCV's
`cv::dnn::DetectionModel` (`cvlab.vision/detect-objects`). It keeps people,
bicycles, cars, motorcycles, buses and trucks, each in its own colour
(`cvlab.pipeline/object-colors`):

| class | colour |
|---|---|
| person | cyan `#00e5ff` |
| bicycle | violet `#b388ff` |
| car | yellow `#ffcc00` |
| motorcycle | pink `#ff4081` |
| bus | green `#00e676` |
| truck | orange `#ff6d00` |

COCO has no van class; vans come out as `car` or `truck`.

The model (24 MB, pinned by SHA-256) is not in git: `bb models` downloads it
to `target/models` (`$CVLAB_MODELS` overrides; `bb test` fetches it if it
can). Like faces, the step is off by default and sits before the filters.
Sliders: `px` is the network input width in 32 px units (20 = 640 px), so
larger values find smaller, distant objects at more CPU cost; `%` is the
minimum confidence. On a 1280×720 Shibuya crossing frame (this VM, CPU),
640 px takes about 35–75 ms and finds little, while 1280 px takes about
150–200 ms and finds the cars, a truck and a few pedestrians. The
umbrella-covered crowd seen from above is mostly missed: tiny YOLO was
trained on street-level photos. Detection runs on the worker thread, so a
slow step lowers the frame rate without freezing the window.

**Core ML detector (macOS, optional).** `detect-objects` and the traffic
`:detector` map take `:model "yolo11s-960-fp16.mlpackage@ne"`: a Core ML
YOLOv8/YOLO11 package (relative to `$CVLAB_MODELS` or absolute) and, after
`@`, the compute units `ne` (Neural Engine), `gpu`, `cpu` or `all`. The
package fixes its square input size, so `:input-width` is ignored. Letterbox,
decode and per-class NMS are native; the same class ids and result shape come
back. Export with Ultralytics, one file per size, fp16 (fp32 is 3-5x slower on
the Neural Engine): `YOLO("yolo11s.pt").export(format="coreml", imgsz=960,
half=True)`, then move it to the models directory. Each (directory, model) loads
once with its own lock, so a `@ne` and a `@gpu` model run in parallel (one feed
each: `bb run coreml-bench <video> 40 <model@ne> <model@gpu>`; add `dump=<dir>`
to write each model's boxes to `<dir>/<model>.edn`).

Under nono the Neural Engine needs the `pi-ane` profile; without it, or if the
compiled model sits where the ANE compiler service cannot read it, Core ML
silently falls back to a slower path (about 150 ms instead of 24 ms at 960;
the library prints an `E5RT ... failed to compile ANE model` line). The library
therefore compiles each package into the temporary directory at load.

## Mat handles and a benchmark

Frames are `cv::Mat` resource handles (`native/cvlab/mat_handle.hpp`, shaped
like `cljn-qt.resource`'s `QImage` handles). Ops take and return Mats, so
nothing converts between steps. Display uses `cvlab::qt::mat_view` to share
aligned Mat buffers; snapshots use OpenCV directly. `cvlab.qt.image` holds
the copying `QImage` benchmark baseline. `cvlab.vision/live-count` counts
Mat handles separately from Qt resources.

`bb bench` (AOT, 640×480 BGR, gray → blur 5 → canny, this VM, 400 frames):

| | per frame |
|---|---|
| Mat handles, 3 ops | 0.49 ms |
| QImage handles, 3 ops | 0.98 ms |
| one op (gray), Mat / QImage | 0.02 ms / 0.30 ms |
| pattern source alone | 1.56 ms |
| source + 3 ops, Mat / QImage | 2.17 ms / 2.58 ms |

The handle path adds almost nothing per op, and dropping conversions halves
the chain. With the synthetic source (drawing is CPU-heavy) the end-to-end gain
is 16%; a camera or file source would make the pipeline a larger share. No
handles leak in any variant. Not compared with Python/PySide yet.

## macOS release

`nix develop -c bb release` creates `release/cljn-cv-lab-macos-<arch>/cljn-cv-lab.app`
plus `release/cljn-cv-lab-macos-<arch>.zip`. The app includes the native libraries
in `Contents/Frameworks`, Cocoa and style plugins in `Contents/PlugIns`, and
Qt configuration, model and face cascade in `Contents/Resources`. Only the
YouTube source needs an external `yt-dlp` accessible to the app.

The default signature is ad hoc. Test a browser download on a clean Mac:
unzip, move the app to Applications and open it in Finder. If blocked and you
trust the build, use **System Settings → Privacy & Security → Open Anyway**
for the app. A single exception isn't guaranteed. Camera consent is separate.

For public distribution use Developer ID Application signing and Apple
notarization. With the signing certificate installed and an existing notarytool
Keychain profile, run on macOS (replace the identity and profile):

```sh
export CVLAB_RELEASE_SIGN_IDENTITY='Developer ID Application: NAME (TEAMID)'
nix develop -c bb release
base="release/cljn-cv-lab-macos-$(uname -m)"
app="$base/cljn-cv-lab.app"
xcrun notarytool submit "$base.zip" --keychain-profile PROFILE --wait
# Only after status Accepted, staple and repackage for GitHub:
xcrun stapler staple "$app" && spctl --assess --type execute -vv "$app" &&
  ditto -c -k --keepParent "$app" "$base-notarized.zip"
```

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
- See [macOS release](#macos-release) for a standalone Finder application.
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

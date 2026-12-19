# ADR: Toolkit-free native layer; QImage code in a separate Qt bridge

- Date: 2026-12-19
- Status: Implemented
- Parent: [gui-shells-and-shared-core](2026-12-19-gui-shells-and-shared-core.md)

## Context

`native/cvlab/cvlab.hpp` mixes three things: OpenCV operations, Qt types in
signatures (`QString` paths, `QImage` ops, `mat_view`), and, through
`mat_handle.hpp`, cljn-qt's resource machinery (`jqt::res::own`,
`holder_of`, the shared `live` counter that `r/live-count` reads). The ImGui
flavour must not parse Qt or cljn-qt headers, and `libcvlab.so` must not link
Qt6Gui.

ClojureNative converts `std::string` both ways (`convert<std::string>` in
`jank/runtime/convert/builtin.hpp`), so `std::string const &` parameters
accept ClojureNative strings, and `std::string` results come back as
strings.

## Decision

### 1. `libcvlab.so`: OpenCV only

`native/cvlab/cvlab.hpp` includes only `<opencv2/core.hpp>` and `<string>`.
Signature changes:

| Today | After |
|---|---|
| `open_file(QString const&)` | `open_file(std::string const&)` |
| `QImage grab(id)` | moved to `qt_bridge` as `grab_image(id)` |
| `QImage gray/blur/canny/threshold(QImage…)` | moved to `qt_bridge` (`image_gray`, …) |
| `QImage mat_view / mat_to_image`, `cv::Mat image_to_mat` | moved to `qt_bridge` |
| `bool mat_save(m, QString)` (via `QImage::save`) | `bool mat_save(m, std::string const&)` via `cv::imwrite` |
| `QString mat_pixel` | `std::string mat_pixel` |
| `QString cascade_dir()` | `std::string cascade_dir()` |
| `QString version()` | `std::string version()` |
| `bool write_test_video(QString …)` | `std::string` path |
| `snapshot_path` (QDir/QDateTime, in `cvlab.main`) | `std::string snapshot_path(std::string const& dir)` in libcvlab (`std::filesystem::create_directories` + `std::chrono` timestamp, same `cvlab-yyyyMMdd-HHmmss-zzz.png` format) |
| `QThread::msleep` (in `cvlab.main`) | `void sleep_ms(int)` in libcvlab (`std::this_thread::sleep_for`) |
| (new) | `double now_seconds()` (steady clock), so the engine has no chrono interop |

`cv::imwrite` needs `opencv_imgcodecs`, so add it to the link list. Check that
`pkgs.opencv` builds it; it does by default. PNG snapshot output must stay
byte-compatible enough for the existing window test, which only checks the
size of the reloaded image.

### 2. `mat_handle.hpp`: self-contained jank resource handle

Rewrite it without `cljn_qt/resource.hpp`. Keep the same design: an opaque
box pointing at a holder with `std::shared_ptr<cv::Mat const>`, an atomic
exchange to free it, a Boehm finalizer registered with
`GC_register_finalizer_no_order`, and `GC_reachable_here` after the use.
About 60 lines. It only includes `cvlab/cvlab.hpp`,
`<jank/runtime/obj/opaque_box.hpp>`, `<gc/gc.h>` and `<atomic>`/`<memory>`.

```cpp
namespace cvlab::handle {
  inline std::atomic<long long> live{0};          // Mats only
  struct holder { std::shared_ptr<cv::Mat const> value; };
  inline constexpr char const *type_name = "cvlab/Mat";
  jank::runtime::object_ref own(cv::Mat m);
  holder *holder_of(jank::runtime::object_ref o);  // nullptr if not a Mat box
  cv::Mat get(jank::runtime::object_ref o);        // throws std::runtime_error if released / wrong type
}
namespace jank::runtime { template <> struct convert<cv::Mat> { … }; }
namespace cvlab {
  bool is_mat(object_ref); bool release(object_ref); bool released(object_ref);
  long long live_count();  void collect();   // collect(): 3x GC_gcollect + GC_invoke_finalizers
}
```

The old "wrong type" error went through `jqt::conv::fail`. It becomes
`std::runtime_error{"expected a cvlab Mat, got <type>"}`. `cvlab.vision/native`
already turns `std::exception` into ex-info with `:phase :cv`.

**Consequence for tests:** `r/live-count` no longer counts Mats. Every
Mat-leak assertion (`pipeline_test`, `window_test`, `canvas_test`,
`detect_test`, `spike_test`, `bench`) switches to `cv/live-count`.
Assertions that are really about QImages (spike/bench QImage paths) keep
`r/live-count`.

**Rule (unchanged):** `mat_handle.hpp` defines `convert<cv::Mat>`, so it is
included from exactly one namespace per module graph: `cvlab.vision`. Other
namespaces call `cvlab.vision`, or include it only if they are guaranteed to
load after `cvlab.vision`. This is the same rule as today; see
cljn-qt `docs/clojurenative-gotchas.md` "convert<T> specializations must be
visible before first use".

### 3. `libcvlab_qt.so`: the Qt bridge

`native/cvlab/qt_bridge.{hpp,cpp}` (namespace `cvlab::qt`) contains
`grab_image`, `image_gray`/`image_blur`/`image_canny`/`image_threshold`,
`mat_view`, `mat_to_image` and `image_to_mat`. It links `libcvlab.so` and
Qt6Gui. Only the `qt` flavour loads it.

ClojureNative side: a new `cvlab.qt.image` namespace (qt flavour) holds
`grab-image`, `->image`, `<-image` and the `image-*` ops, moved out of
`cvlab.vision`. `cvlab.vision/release!` and `released?` handle only Mats.
`cvlab.qt.image/release!` handles both (Mat via vision, QImage via `r/`).

### 4. `cvlab.vision` API after the change

Unchanged: `open!`, `close!`, `open-count`, `grab`, `mat?`, `size`,
`channels`, `pixel`, `save!`, `gray`, `blur`, `canny`, `threshold`,
`detect-faces`, `cascade-path`, `blank`, `write-test-video!`, `version`.

Changed: `release!` and `released?` are Mat only and throw ex-info for
anything else.

New: `live-count`, `collect!`, `snapshot-path`, `sleep-ms`, `now-seconds`.
The last three are used by the engine, which therefore needs no interop of
its own.

Removed (moved to `cvlab.qt.image`): `grab-image`, `->image`, `<-image`,
`image-gray`, `image-blur`, `image-canny`, `image-threshold`.

## Consequences

- The ImGui flavour's JIT parses `opencv2/core.hpp` plus jank headers, and no
  Qt.
- `bb` builds two native libs, with separate staleness checks (babashka ADR).
- The canvas Qt code keeps using `cvlab::qt::mat_view` for zero-copy
  painting.

## Validation

- `bb test qt` is green: all six existing tests, with the leak checks moved to
  `cv/live-count`.
- `nm -D target/libcvlab.so | grep -c Q` = 0, and `ldd target/libcvlab.so`
  shows no Qt.
- `grep -rn "Q[A-Z]\|cljn_qt" native/cvlab/cvlab.hpp native/cvlab/mat_handle.hpp`
  is empty. `bb check:boundary` covers this.

## Implementation notes

Step 1: all six offscreen Qt tests passed and `bb bench 100` reported zero
leaks. Mixed Mat/image checks sum the two counters. `nm -D` and `ldd` found
no Qt in `libcvlab.so`. The pipeline test also passed via JIT with only
`src:test`, OpenCV and libcvlab (no Qt flags or cljn-qt modules).

The Qt namespaces that call native Mat APIs include the guarded handle
header after requiring `cvlab.vision`. `cvlab.qt.image` reuses `cv/native`
for the same error translation. Snapshot and timing calls in the existing
window already use the core helpers.

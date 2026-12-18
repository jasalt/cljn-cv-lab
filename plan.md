# Review: an OpenCV desktop app with ClojureNative (jank) and cljn-qt

Reviewed 2026-12-18 against `jasalt/cljn-qt` (master), its sibling consumer
`jasalt/jank-synth`, and jank-lang.org / the ClojureNative rename post
(2026-12-11). Code sketches below are **design sketches that have not been
compiled**. The sandbox used for this review has no ClojureNative, Qt 6 or
OpenCV. Treat API spellings as close but unverified.

---

## 1. Verdict

It fits well. OpenCV is a plain C++ library, and C++ interop is ClojureNative's
main selling point: headers are included directly, and templates, overloads and
RAII work without bindings. cljn-qt already provides most of what a
camera/filter demo needs:

| Need | cljn-qt today | Fit |
|---|---|---|
| Window, sliders, buttons, combo boxes | `qt/make`, declarative `ui/mount!` driven by atoms | ✅ |
| Image value that can cross threads | `cljn-qt.resource` `QImage` handles (reentrant, GC-finalized, `release!`) | ✅ Main integration point |
| Calling arbitrary C++ that takes and returns `QImage` | Typed interop: `QImage` params take handles, results become handles | ✅ |
| Showing an image | No image command in `cljn-qt.paint` yet. `QLabel` + `QPixmap` through `native/with` works | ⚠️ Workaround needed |
| Background capture loop | `cljn-qt.task/worker` (future + coalesced GUI delivery + back-pressure) | ✅ |
| Periodic GUI tick | `QTimer` is in the class whitelist | ✅ |
| Live tuning from the editor | nREPL in JIT mode (`./dev`), var-based handlers | ✅ This is the demo's selling point |
| Distributable binary | AOT `compile` (no nREPL) | ✅ |
| Platform | Linux x86-64 only, Nix/devenv recommended | ⚠️ |

**What makes it worth showing:** an OpenCV pipeline described as **Clojure
data**, edited live from the REPL or the UI, running at native speed with no
binding layer. Python+OpenCV+PySide is the obvious comparison, and cljn-qt
already documents PySide parity (`docs/pyside-parity.md`).

---

## 2. Relevant facts from the source

- **Resources** (`src/cljn_qt/resource.hpp`): a `QImage` is owned by an
  `opaque_box` holding `shared_ptr<QImage const>`, with a Boehm finalizer.
  There is a `convert<QImage>` specialization, so any `cpp/raw` function with
  the signature `QImage f(QImage const&, ...)` can be called with handles
  directly. The resource test shows exactly this (`inverted`, `width_of`).
- **Paint** (`docs/qt-api/paint.md`): commands are data (`:background`,
  `:polyline`). Its limits section says *"Text, images, transforms … remain
  future work"*. Overlays such as detection boxes can be drawn as polylines
  today, but the frame itself cannot be painted.
- **Native access** (`docs/qt-api/native.md`): `(n/with [l QLabel id] ...)`
  runs on the GUI thread and gives a typed pointer, so
  `setPixmap(QPixmap::fromImage(img))` is possible. `QPixmap` is GUI-thread
  only, which is fine inside `with`.
- **Threads** (`docs/qt-api/threads.md`): `future` works. Timed `deref`,
  `future-cancel`, `pmap` and agents don't. Do not run ClojureNative code on
  `QThreadPool`/QtConcurrent threads (GC registration is untested). Pure C++
  on those threads is fine.
- **Gotchas that matter here** (`docs/clojurenative-gotchas.md`):
  - *Native pointers/values stay inside one fn body.* Fn params are
    `object_ref`, so a raw `cv::Mat` can't be passed between `defn`s. It
    needs a boxed handle (see §4.2) or C++ helpers.
  - `cpp/new` allocates on the GC heap, so don't `cpp/new` a
    `cv::VideoCapture` and expect normal `delete` semantics.
  - `convert<T>` specializations must be defined in exactly **one** header,
    included before first use.
  - A macro can't declare `cpp/raw` and use it in the same expansion. Put
    C++ in top-level forms or headers.
  - `catch :default` binds `nil`. Catch `cpp/jank.runtime.object_ref` and
    `cpp/std.exception` (OpenCV throws `cv::Exception`, which derives from
    `std::exception`).
  - Integer `+`/`*` wraps at 32 bits (ClojureNative#1208). Keep pixel math in C++.
- **Build** (`build.sh`, `dev`, `docs/using-as-a-library.md`): flags come
  from `pkg-config` and are split into `-I x`/`-L x`/`-lfoo`. OpenCV is added
  the same way (`pkg-config --cflags --libs opencv4`). jank-synth already
  shows the "own native lib + cljn-qt from a sibling checkout" layout
  (`scripts/env.sh`, `native/`, `target/lib*.so`).
- **Rename**: the `jank` binary, `.jank` files and `:jank` reader conditional
  are deprecated in favour of `cljn`, `.cljn` and `:cljn`. They are still
  supported "for a while", and cljn-qt still uses `jank`/`.jank`. A demo
  started now should expect a mechanical rename later.

---

## 3. Proposed demo: `cljn-cv-lab`

A single window with:

```
┌──────────────────────────────────────────────┬─────────────────────────┐
│                                              │ Source: [Camera 0 ▾]    │
│            live frame (QLabel)               │ Pipeline:               │
│                                              │  ☑ grayscale            │
│                                              │  ☑ gaussian blur  k [5] │
│                                              │  ☑ canny lo[50] hi[150] │
│                                              │  ☐ face detect          │
│                                              │ [+ add step]            │
├──────────────────────────────────────────────┤ [Snapshot] FPS: 29.8    │
│ status / errors                              │                         │
└──────────────────────────────────────────────┴─────────────────────────┘
```

- **Source:** camera (`cv::VideoCapture(0)`), video file, or a synthetic test
  pattern. The test pattern makes the app run headless in CI with
  `QT_QPA_PLATFORM=offscreen`.
- **Pipeline:** an atom containing a vector of step maps. The side panel is a
  `ui/mount!` view of that atom. Sliders `swap!` it. Evaluating
  `(swap! pipeline conj {:op :threshold :t 128})` in the REPL changes the
  running app instantly.
- **Snapshot:** `r/save-image!` on the current frame handle.
- **Stretch goals:** Haar-cascade face detection whose rects come back as
  Clojure maps and are drawn as an overlay; side-by-side input/output; a
  pipeline saved as EDN.

Showcase points, in priority order:

1. **REPL-driven computer vision.** Change parameters or redefine a step
   function while frames are flowing.
2. **Data-driven pipeline.** Steps are plain maps, and the UI is a function
   of that data.
3. **No bindings.** OpenCV headers are included directly. Compare with
   writing pybind11/JNI/JavaCV wrappers.
4. **Native AOT binary** from the same source.

---

## 4. Architecture

```
 worker thread (future, cljn-qt.task/worker)        GUI thread (Qt event loop)
 ───────────────────────────────────────────        ───────────────────────────
 cvlab::grab(src-id)  ─► cv::Mat (C++)
 run pipeline (C++ ops driven by step data)
 cvlab::to_qimage(mat) ─► QImage handle  ──emit!──► :on-event [handles…]
                                                     take last, release! rest
                                                     n/with QLabel → setPixmap
                                                     update FPS atom
         ▲                                                 │
         └──────── reads @pipeline (immutable value) ◄─────┘ sliders swap! atom
```

### 4.1 Layering: keep `cv::Mat` in C++, cross with `QImage` handles (recommended first)

A small C++ header, `native/cvlab/cvlab.hpp`, owns all OpenCV state. It
follows cljn-qt's own pattern of integer ids plus a C++ registry. ClojureNative
sees only integers, keywords/numbers and `QImage` handles. This avoids every
pointer-lifetime and GC gotcha listed above.

```cpp
// native/cvlab/cvlab.hpp  (sketch, uncompiled)
#pragma once
#include "cljn_qt/resource.hpp"        // convert<QImage> lives there; include, don't redefine
#include <opencv2/core.hpp>
#include <opencv2/imgproc.hpp>
#include <opencv2/videoio.hpp>
#include <opencv2/objdetect.hpp>
#include <mutex>
#include <unordered_map>

namespace cvlab
{
  // ---- sources: integer ids, owned by C++ (never cpp/new'd from ClojureNative)
  inline std::mutex m;
  inline std::unordered_map<long long, cv::VideoCapture> caps;
  inline long long next_id{ 1 };

  inline long long open_camera(int index)
  {
    cv::VideoCapture c{ index, cv::CAP_V4L2 };
    if(!c.isOpened()) throw std::runtime_error{ "cvlab: camera not available" };
    std::lock_guard l{ m };
    caps.emplace(next_id, std::move(c));
    return next_id++;
  }
  inline long long open_file(QString const &path) { /* same with path.toStdString() */ }
  inline void close(long long id) { std::lock_guard l{ m }; caps.erase(id); }

  // ---- conversions (copying: the QImage must outlive the Mat buffer)
  inline QImage to_qimage(cv::Mat const &mat)
  {
    switch(mat.type())
    {
      case CV_8UC1: return QImage(mat.data, mat.cols, mat.rows, int(mat.step), QImage::Format_Grayscale8).copy();
      case CV_8UC3: return QImage(mat.data, mat.cols, mat.rows, int(mat.step), QImage::Format_BGR888).copy();
      case CV_8UC4: return QImage(mat.data, mat.cols, mat.rows, int(mat.step), QImage::Format_ARGB32).copy();
      default: throw std::runtime_error{ "cvlab: unsupported Mat type" };
    }
  }
  inline cv::Mat to_mat(QImage const &img)   // for file-loaded / test-pattern input
  {
    auto i{ img.convertToFormat(QImage::Format_BGR888) };
    return cv::Mat(i.height(), i.width(), CV_8UC3, (void *)i.constBits(), i.bytesPerLine()).clone();
  }

  // ---- ops: one small function per step, QImage in, QImage out
  inline QImage gray(QImage const &i)  { cv::Mat o; cv::cvtColor(to_mat(i), o, cv::COLOR_BGR2GRAY); return to_qimage(o); }
  inline QImage blur(QImage const &i, int k) { cv::Mat o; cv::GaussianBlur(to_mat(i), o, { k | 1, k | 1 }, 0); return to_qimage(o); }
  inline QImage canny(QImage const &i, double lo, double hi) { /* ... */ }

  inline QImage grab(long long id)
  {
    cv::Mat f;
    { std::lock_guard l{ m }; auto it{ caps.find(id) };
      if(it == caps.end() || !it->second.read(f)) throw std::runtime_error{ "cvlab: no frame" }; }
    return to_qimage(f);
  }
}
```

This works, but a QImage↔Mat copy at every step costs roughly 1 MB per step
at 640×480. That's acceptable for a demo of 3–5 steps at 30 fps. §4.2 removes
the copies.

### 4.2 Better: `cv::Mat` as a first-class handle (`convert<cv::Mat>`)

`cv::Mat` is reference counted and safe to release from any thread. That
satisfies the same criterion cljn-qt uses for `QImage` ("only reentrant types
are resources"). Adding a `cvlab::res` holder with a `convert<cv::Mat>`
specialization would mirror `resource.hpp`. **Define the specialization in one
header only.** Then:

- `(cpp/cv.Canny m out 50 150)` style calls can take Mat handles directly.
- Each step can be a normal ClojureNative `defn` taking and returning a Mat
  handle, which sidesteps the "native values stay inside one fn body" rule.
- Only the final frame is converted to `QImage`.

This is the most interesting technical showcase ("OpenCV values as Clojure
values"). It is also the best candidate to propose to cljn-qt as a generic
extension point: a `defresource` macro or header template for any reentrant,
copy-cheap C++ type.

### 4.3 Pipeline as data

```clojure
;; src/cvlab/pipeline.jank  (sketch, uncompiled)
(ns cvlab.pipeline
  (:include "cvlab/cvlab.hpp"))

(defonce pipeline
  (atom [{:op :gray  :on? true}
         {:op :blur  :on? true :k 5}
         {:op :canny :on? true :lo 50 :hi 150}]))

(defmulti step (fn [img s] (:op s)))
(defmethod step :gray  [img _]              (cpp/cvlab.gray img))
(defmethod step :blur  [img {:keys [k]}]    (cpp/cvlab.blur img (cpp/cast cpp/int k)))
(defmethod step :canny [img {:keys [lo hi]}] (cpp/cvlab.canny img (double lo) (double hi)))

(defn run-pipeline [img steps]
  (reduce (fn [img s]
            (if (:on? s)
              (let [out (step img s)]
                (r/release! img)     ; frames are big; don't wait for the finalizer
                out)
              img))
          img steps))
```

Re-evaluating a `defmethod` or `swap!`ing the atom takes effect on the next
frame. Make sure the variadic-closure and nested-loop gotchas don't come up in
this code. `defmulti` should be smoke-tested early on the current
ClojureNative, because it is less exercised than `defn`/`case`. Fall back to
`case` if it fails.

### 4.4 Capture loop

Option A uses `cljn-qt.task/worker` (recommended):

```clojure
(def cam (task/worker
           (fn [{:keys [emit! cancelled?]}]
             (let [src (cpp/cvlab.open_camera 0)]
               (try
                 (while (not (cancelled?))
                   (emit! (run-pipeline (cpp/cvlab.grab src) @pipeline)))
                 (finally (cpp/cvlab.close src)))))
           {:on-event     #'show-frames!     ; GUI thread, gets a vector of handles
            :max-buffered 2                  ; back-pressure: drop latency, not memory
            :owner        window}))

(defn show-frames! [frames]
  (doseq [f (butlast frames)] (r/release! f))      ; keep only the newest
  (let [f (last frames)]
    (n/with [l QLabel view-id]
      (cpp/.setPixmap l (cpp/QPixmap.fromImage f)))
    (r/release! f)
    (swap! stats tick-fps)))
```

Option B uses a `QTimer` at 33 ms that grabs and processes on the GUI thread.
It is simpler and good enough for a first spike. The GUI stalls for however
long the pipeline takes, so it's fine for light filters and bad for detection.

**Do not** use QtConcurrent/QThreadPool for ClojureNative code. C++-only
parallelism inside an op (OpenCV's own TBB/pthreads backend) is fine and
happens automatically.

### 4.5 Displaying frames: two routes

1. **Now:** a `QLabel` with `setPixmap` via `native/with`, as above. Add
   `setScaledContents` or scale in `to_qimage` for resizing.
2. **Better, and contributes back:** add an `:image` command to
   `cljn-qt.paint` (`p.drawImage(target-rect, get<QImage>(handle))` in
   `paint.hpp`, validation in `paint.jank`). The frame and detection
   overlays (`:polyline` boxes) then come from one data description:

   ```clojure
   (defn draw [_ w h]
     (into [[:image @current-frame {:fit :contain}]]
           (for [{:keys [x y width height]} @faces]
             [:polyline "#ffcc00" 2 [[x y] [(+ x width) y] [(+ x width) (+ y height)] [x (+ y height)] [x y]]])))
   ```

   This closes a gap that `docs/qt-api/paint.md` already lists as future work.
   The demo would then be an honest motivating use case for it.

---

## 5. Build and environment

`devenv.nix` additions, based on cljn-qt's and jank-synth's:

```nix
packages = [ jank qt.qtbase qt.qtwayland pkgs.opencv pkgs.gcc pkgs.pkg-config ];
```

- Use OpenCV from the **same nixpkgs revision** as ClojureNative and Qt (the
  pin in `devenv.yaml`). Mixing glibcs is the main failure mode that
  cljn-qt's README warns about.
- Check how nixpkgs' `opencv` is built. You want videoio with V4L2 (and
  ffmpeg for files). It must not have a Qt 5 `highgui` backend, which would
  pull a second Qt into the process. Don't use `cv::imshow`/`waitKey` at
  all; Qt is the UI.
- Flags: extend the existing loop to
  `pkg-config --cflags --libs Qt6Widgets opencv4`. You can narrow `-l` to
  `opencv_core opencv_imgproc opencv_videoio opencv_imgcodecs opencv_objdetect`.
  JIT mode (`run-main`) needs the `-l` flags too, so the JIT can load the
  `.so` files.
- Include granular headers (`opencv2/core.hpp`, `imgproc.hpp`, …), not
  `opencv2/opencv.hpp`. ClojureNative JIT-parses included headers, and
  OpenCV's umbrella header is large. **Measure the first-load time early**,
  because it determines whether REPL iteration feels instant.
- If the JIT has trouble with heavy template code in OpenCV headers, use the
  jank-synth approach: compile `native/cvlab/*.cpp` into `target/libcvlab.so`
  with clang, and expose only a thin header of plain functions to
  ClojureNative. This is the most robust choice and costs little.
- Remember `-D QT_NO_KEYWORDS`. After `rm -rf target/_cache`, rebuild
  whenever a `.hpp` changes.

Suggested layout (a sibling checkout like jank-synth):

```
../clojurenative   ../cljn-qt   cljn-cv-lab/
                                 ├─ devenv.nix / devenv.yaml
                                 ├─ scripts/env.sh        # flags, builds target/libcvlab.so
                                 ├─ dev / run / run-tests
                                 ├─ native/cvlab/{cvlab.hpp,cvlab.cpp}
                                 ├─ src/cvlab/{main,pipeline,ui,capture}.jank
                                 ├─ test/cvlab/pipeline_test.jank   # offscreen, test-pattern source
                                 └─ assets/haarcascade_frontalface_default.xml
```

---

## 6. Risks and open questions

| Risk | Impact | Mitigation |
|---|---|---|
| ClojureNative is pre-beta and mid-rename | Breakage on upgrade; `jank`→`cljn`, `.jank`→`.cljn` | Pin nixpkgs + ClojureNative commit; plan one rename pass |
| cljn-qt is a single-author research library (Linux x86-64, Qt 6.11 tested) | API churn | Vendor or pin a commit; keep CV code independent of cljn-qt where possible |
| Large frames with a conservative GC and finalizers | Memory growth at 30 fps (~36 MB/s at 640×480 BGRA) | `release!` every intermediate frame; watch `r/live-count`; `:max-buffered` 1–2 |
| JIT parse time of OpenCV headers | Slow REPL start | Granular includes, or a prebuilt `libcvlab.so` with a thin header |
| GUI blocked > 5 s (`*gui-timeout-ms*`) | "GUI thread busy" errors from workers | Never process on the GUI thread in option A; keep `on-event` cheap |
| No timed `deref` / `future-cancel` | Shutdown hangs | Cooperative `cancelled?`, which `task/worker` already provides; close the camera in `finally` |
| Camera access inside the Nix env (V4L2 permissions, Wayland) | Demo fails on stage | Test-pattern and video-file sources as fallback; `qtwayland` already in packages |
| `cv::Exception` crossing into ClojureNative | Unhandled native exception | Catch `cpp/std.exception` in workers; better, translate to `ex-info` at the helper boundary, as `native/with` does |

Open questions to settle in a short spike:

1. Does `defmulti` or `case` dispatch on keywords behave correctly in the
   pinned ClojureNative?
2. Can `cpp/cv.*` be called directly from ClojureNative (overloads with
   `cv::InputArray`/`OutputArray` proxies), or does every op need a C++ wrapper?
   The jank site claims overload resolution "just works", but `InputArray`'s
   implicit conversions are a demanding test case.
3. What do JIT startup time and steady-state fps look like for
   gray→blur→canny at 640×480, compared with an equivalent Python/PySide script?
   That number is the core of the showcase.

---

## 7. Suggested plan

| Step | Output | Size |
|---|---|---|
| 0. Spike | `cpp/raw` + `QImage gray(QImage)` using OpenCV, called with an `r/load-image` handle and saved with `r/save-image!`. Proves headers, linking and the JIT | ½ day |
| 1. Window | QLabel + QTimer (option B) showing camera or test pattern | ½ day |
| 2. Pipeline as data | Atom + step functions + `ui/mount!` side panel with sliders; nREPL demo script | 1 day |
| 3. Worker | Switch to `task/worker` (option A), FPS counter, snapshot | ½ day |
| 4. Mat handles | `convert<cv::Mat>` resource (§4.2), drop per-step copies, benchmark | 1 day |
| 5. Paint `:image` | Extend `cljn-qt.paint` with an image command plus face-detection overlays | 1 day |
| 6. Packaging | AOT binary, offscreen tests with the test-pattern source, README + screencast | ½ day |

Steps 0–3 already give a convincing demo. Steps 4–5 are what make it a
showcase of ClojureNative itself rather than just a Qt app.


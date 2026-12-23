# The CV lab

`qt.main` and `imgui.main` are the same app in two GUI toolkits. A window shows
the test pattern, a camera, a video file or a YouTube video / livestream. A
worker thread (`cvlab.engine`) runs each frame through the pipeline; the UI
thread only shows the newest result, so a slow step lowers the frame rate
without freezing the window. The pipeline is an atom of step maps, and the side
panel is a view of that atom. *Snapshot* saves the frame on screen as a PNG in
`snapshots/`.

![Road-user detection in the Qt lab](img/lab-road-users.jpg)

## YouTube source

Pick *Youtube video / livestream* in the source combo, paste a URL into the
bar beside it, and press Open (or Enter). The system `yt-dlp` resolves the
page URL to a media URL (video only, max 720p), which OpenCV's FFmpeg backend plays.
yt-dlp is not pinned in the flake on purpose: YouTube changes often, so keep
it updated separately (`dnf install yt-dlp`, `pipx upgrade yt-dlp` or
`yt-dlp -U`). Set `CVLAB_YT_DLP=/path/to/yt-dlp` to use another copy. Media
URLs expire after some hours; when a stream stops, press Open again.
yt-dlp is killed after 30 s (`CVLAB_YT_DLP_TIMEOUT_MS`); FFmpeg opens time out
after 15 s and reads after 10 s.

## From the REPL

Start `bb dev qt` or `bb dev imgui`.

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

## Overlays and face detection

![face overlay](img/faces.png)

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

## Road users: people and vehicles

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

## Core ML detector (macOS, optional)

`detect-objects` and the traffic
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

### YOLO11s license

Ultralytics' YOLO models are AGPL-3.0, also after export to Core ML. This project
doesn't ship them: you export the package yourself, and `bb release` bundles only
YOLOv4-tiny. Before distributing an app with YOLO11s inside, check the AGPL-3.0
terms or Ultralytics' commercial license.

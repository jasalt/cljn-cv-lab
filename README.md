# cljn-cv-lab

Computer vision on live video, written in ClojureNative (jank), a Clojure that
compiles to native code and calls C++ directly. OpenCV does the image work, with
[Qt](https://github.com/jasalt/cljn-qt) and
[Dear ImGui](https://github.com/kylc/jank-imgui) for the windows. You can change
the running pipeline from a REPL.

There are two things to play with:

- **The CV lab:** point it at a camera, file or YouTube stream and stack filters
  and detectors.
- **The Shibuya traffic demo:** two livestreams of the famous Tokyo crossing,
  with people and vehicles detected, tracked and counted.

https://github.com/user-attachments/assets/9deae54a-1dc1-4ade-b374-be023b270652

*Analysing a [Shibuya livestream](https://www.youtube.com/watch?v=5B4LmH4JbnY).*

## Quick start

You need [Nix](https://nixos.org/download/) with flakes enabled, on Linux
(x86-64) or an Apple Silicon Mac. The GUI bindings come from sibling
checkouts, so [set those up first](docs/setup.md). Then:

```sh
nix develop          # a shell with everything needed
bb run qt.main       # builds, then opens the lab with a test pattern
```

## What you can run

Run these inside `nix develop`.

| Command | What you get | Needs |
|---|---|---|
| `bb run qt.main` | [CV lab](#cv-lab), Qt | |
| `bb run imgui.main` | [CV lab](#cv-lab), Dear ImGui | Linux |
| `bb dev qt` or `bb dev imgui` | The lab with a REPL for live editing | |
| `bb run traffic.main` | [Traffic demo](#shibuya-traffic-demo) on test patterns | |
| `bb run traffic.main traffic.edn` | Traffic demo on the two livestreams | `yt-dlp`, `bb models` |
| `bb run traffic.web traffic.edn` | Traffic demo [in a browser](docs/traffic.md#in-a-browser), no Qt | `yt-dlp`, `bb models` |
| `bb traffic:day` | Traffic demo on a daytime recording, analysis on | a recording, `bb models` |
| `bb record traffic.edn 360` | Records both livestreams for 6 minutes | `yt-dlp`, `ffmpeg` |
| `bb run label.main <recording.ts>` | [Label window](#label-window) for marking up a recording | a recording |

`bb models` downloads the default detector (24 MB). Tests, benchmarks and small
examples are in [development](docs/development.md).

### CV lab

Pick a source, then add, tune and remove steps while it runs. Start on a source
with `--camera 0`, `--file clip.mp4` or `--youtube URL`.
[More about the lab](docs/lab.md)

![Road users detected in the Qt lab](docs/img/lab-road-users.jpg)

The same app is built twice to compare two styles of GUI programming:

| Qt (retained) | Dear ImGui (immediate) |
|---|---|
| ![Qt lab](docs/img/qt.png) | ![ImGui lab](docs/img/imgui.png) |

### Shibuya traffic demo

One camera looks down on the crossing, the other sees it from the street. Each
feed gets its own detection, tracking and counts, and a slider lines the two up
in time. [More about the traffic demo](docs/traffic.md)

![Traffic demo on a daytime recording](docs/img/traffic-live.jpg)

| Scene page: draw zones, gates and masks | Pairs page: match landmarks between cameras |
|---|---|
| ![Scene page](docs/img/traffic-scene.jpg) | ![Pairs page](docs/img/traffic-pairs.jpg) |

No network? Without a config it runs on
[test patterns](docs/img/traffic-synthetic.jpg).

### Label window

Scrub through a recording, mark vehicles crossing the gate and box crowds, to
have something to check the detectors against.

![Label window](docs/img/label.jpg)

## What we've found so far

These are small experiments, mostly on an M1 Pro, not general benchmarks.

- **A small modern detector goes a long way.** YOLO11s caught 9 of 10 labelled
  vehicle crossings at night; the default YOLOv4-tiny caught 5.
  [Detectors](docs/measurements/2026-12-20-onnx-detectors.md) ·
  [night cycle](docs/measurements/fnn-night-cycle.md)
- **It runs in real time on a Mac.** YOLO11s takes about 24 ms per frame on the
  Neural Engine and 26 ms on the GPU. With one feed on each, neither slows down.
  [Timings](docs/measurements/2026-12-20-onnx-detectors.md#native-core-ml-detector-no-python)
- **Dense crowds are still unsolved.** Ordinary detectors miss most of the crowd.
  A crowd-density model sees it, but its totals vary about twofold with image
  scale. [Density model](docs/measurements/2026-12-20-onnx-detectors.md#density-model-dm-count-12o)
- **Combining the cameras is unfinished.** The time offset between the feeds is
  still a rough guess, and matching vehicles across them needs calibration.
  [Plan](docs/dual-camera-plan.md)

## Documentation

- [Setup and running](docs/setup.md): checkouts, tasks, troubleshooting
- [CV lab](docs/lab.md): sources, REPL, detectors
- [Traffic demo](docs/traffic.md): pages, recording, offset, status
- [Architecture](docs/architecture.md): code layout, Qt against ImGui, and the
  [decision records](docs/adr/README.md)
- [Development](docs/development.md): benchmarks, examples, notes
- [macOS release](docs/release.md): building a standalone app
- [Upstream issue drafts](docs/upstream-issues/README.md): compiler and library
  problems found along the way

## License

[MPL-2.0](LICENSE). This covers the project's own code and docs, not the camera
footage shown in screenshots and test images, which belongs to the broadcasters,
or the detector models, which have their own licenses. YOLO11s is AGPL-3.0 and
isn't included; see [the note on using it](docs/lab.md#yolo11s-license).

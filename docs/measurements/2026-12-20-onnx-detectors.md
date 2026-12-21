# Newer detectors on the labeled FNN night cycle and the rainy crowd

Same 120 s labeled cycle, 10 events, gate, tracker, stride 3 and 1 s matching rule as [fnn-night-cycle.md](fnn-night-cycle.md). Detections come from Python (OpenCV 4.9 for YOLOX ONNX, Ultralytics/PyTorch CPU for YOLOv8 and YOLO11) and go through the repository's own `traffic/advance`. Experiment scripts are in `bench/onnx-experiments/`. The licensing question is out of scope here; YOLOv8/YOLO11 are AGPL-3.0 and YOLOX is Apache-2.0.

## Vehicle crossings

"Strict" needs the right class; "any vehicle" accepts car, truck, bus or motorcycle for a car or truck label.

| Detector, width | Strict hits | Strict false | Any-vehicle hits | Any-vehicle false | Median ms/frame |
|---|---:|---:|---:|---:|---:|
| YOLOv4-tiny 960 (Darknet, repo) | 5 | 2 | – | – | – |
| YOLOv4 640 (Darknet) | 8 | 3 | – | – | ~250* |
| YOLOv4 960 (Darknet) | 9 | 2 | – | – | ~500* |
| YOLOv8s 1280 | 8 | 8 | 10 | 6 | 196* |
| YOLO11s 1280 | 9 | 5 | 10 | 4 | 208* |
| YOLOv8x 1280 | 9 | 4 | 9 | 4 | 851* |
| YOLOX-m 960 | 9 | 4 | 9 | 4 | 547* |
| YOLOX-x 960 | 8 | 8 | not scored | not scored | 1319* |

\* Two replays ran at the same time on the 8-core M1 Pro, so these are inflated, not benchmarks. YOLOv4 timings are estimated from the earlier concurrent replays. Python overhead and pre/post-processing are included for the new models.

- Several new models get 9 of 10 on strict class matching. YOLO11s and YOLOv8s reach 10 of 10 only when the class is ignored: the white car at 114.2 s is the one event they report with a truck label. The small models are the surprise: YOLOv8s and YOLO11s match or beat full YOLOv4 on hits at about the same cost, and far above the tiny model that ships.
- The false events are mostly one real vehicle counted twice or relabeled (a truck then a car, a bus and a truck at 207.5 s). The tracker never merges those. If the product reports total vehicles rather than classes, "any vehicle" is the number to read; on that basis YOLO11s is best here (10 hits, 4 false), but 4 of 14 events being double counts is not acceptable.
- All of this is one cycle with 10 labeled events. Differences of one or two events are noise, so I do not rank these models against each other beyond "all clearly beat tiny".

## Crowd (rainy still)

The still is `docs/img/multicam-fnn-0s.jpg` with hundreds of umbrellas. Person boxes found:

| Test | Result |
|---|---|
| Full frame, YOLOX s/m/x at 640/960/1280 | 1–5 |
| Full frame, YOLOv8s / YOLO11s / YOLOv8x at 640/1280/1920 | 0–2 |
| 3× upscaled crops of three crowd areas, conf 0.25, YOLOv8s / 11s / 8x / YOLOX-m | 0–2 each |
| Same crops at conf 0.10 | v8s/11s 0–1, v8x 1–4, **YOLOX-m 14, 7 and 3** |
| `umbrella` class, YOLOv8x at 1280 and 1920, conf 0.15 | 4 and 2 |

No tested model counts the crowd. Lowering the threshold lets YOLOX-m reach 14 people in one crop, which is still a small fraction of the crowd; I did not inspect those boxes for false positives. The still shows hundreds of people. Pedestrian counting from this elevated, rainy viewpoint needs crowd-density counting or a purpose-trained model, not a different COCO detector. I did not evaluate a density model.

## What this changes

- Vehicle counting is plausible with a small modern detector, not only a 250 MB Darknet model. This is the best lead, but it still needs a daytime and rainy vehicle fixture and a native decoder or ONNX path in the engine. YOLOX ONNX loaded in Python OpenCV 4.9 with custom decoding (`yolox.py`). I have not tried it in the repository's native OpenCV 4.13 build, and Ultralytics exports would need different decoding.
- Pedestrian totals stay out of scope until a crowd model is tried.
- No repository code changed; the default detector is still YOLOv4-tiny.

## Apple hardware timings (YOLO11s, Core ML)

M1 Pro, run under nono with the `pi-ane` profile (GPU, IOSurface, Neural Engine clients). Random-image input, 40 predictions after warm-up, `coremltools` `predict`, one process unless stated. Square input; the scripts are in `bench/onnx-experiments/` (`cu2.py`, `cpuuse.py`).

| Export / compute units | 640 | 960 | 1280 |
|---|---:|---:|---:|
| fp32, GPU | 13 ms | 27 ms | 42 ms |
| fp32, Neural Engine | 43 ms | 103 ms | 176 ms |
| **fp16, GPU** | 13 ms | 25 ms | 40 ms |
| **fp16, Neural Engine** | **8 ms** | **23 ms** | **35 ms** |

- The Neural Engine needs an fp16 export: fp32 runs 3–5× slower on it.
- With fp16, GPU and Neural Engine are about equal at 960 and 1280. The Neural Engine is faster at 640.
- **Running both at once costs almost nothing.** One process on each engine gave 13/9 ms at 640, 26/25 ms at 960 and 41/40 ms at 1280, against 13/8, 25/23 and 40/35 alone. That is about 80 fps combined at 960.
- **CPU use is small.** At 960, 8 s of back-to-back predictions: CPU-only 18 fps using 182% of a core (101 CPU-ms/frame); GPU 40 fps at 26% of a core (6.4 CPU-ms/frame); Neural Engine 43 fps at 32% (7.4 CPU-ms/frame). Either accelerator leaves the CPU free for capture, tracking and UI. These figures are for the `predict` call only, not the Python pre- and post-processing.
- Earlier "NE 40 ms at 640" in the conversation was wrong. My export loop had overwritten one package, so those runs were all 1280.

### Accuracy of the Core ML fp16 export on the labeled night cycle

Same cycle, labels, tracker and matching rule. Core ML fp16, every third frame, all three run at once (so latency is inflated and includes Python):

| Width | Strict hits | Strict false | Any-vehicle hits | Any-vehicle false | Replay median |
|---|---:|---:|---:|---:|---:|
| 640 | 7 | 2 | 8 | 1 | 17 ms |
| 960 | 8 | 2 | 8 | 2 | 62 ms |
| 1280 | 8 | 8 | 9 | 7 | 62 ms |
| PyTorch fp32 1280 (earlier) | 9 | 5 | 10 | 4 | – |

- 960 is the best trade-off here: 8 of 10 with 2 false events. 1280 doubles the false events with no extra strict hits. 640 loses one more event.
- Moving from PyTorch fp32 to Core ML fp16 at 1280 cost one hit and added three false events. With 10 labels this is within noise, but I cannot claim parity.
- Not measured: Core ML with the NMS step baked in, 2-feed accuracy, daytime or rain, and real capture-to-count latency.

## Native Core ML detector (no Python)

`cvlab/detect-objects` with `:model "yolo11s-960-fp16.mlpackage@ne"` (`native/cvlab/mac_coreml.mm`, letterbox/decode/per-class NMS in `cvlab.cpp`). `bb run coreml-bench target/recordings/fixture-1/fnn.ts 40 ...`: 40 frames one second apart, whole `detect-objects` call (resize, Core ML, decode, NMS), conf 0.25, 1280×720 frames.

| Detector | p50 | p95 | fps | objects/frame |
|---|---:|---:|---:|---:|
| YOLOv4-tiny, OpenCV DNN, 640 | 18.3 ms | 19.8 ms | 54.7 | 1.35 |
| YOLO11s fp16 960, GPU | 26.3 ms | 27.5 ms | 38.0 | 5.62 |
| YOLO11s fp16 960, Neural Engine, alone | ≈24 ms | – | ≈42 | – |
| both at once (one worker each) | NE 23.7 ms, GPU 26.3 ms | 25.4 / 27.2 | 42.6 + 37.9 | – |

- Native timing matches the `coremltools` timing (25 and 23 ms): the extra resize and decode are small.
- YOLOv4-tiny is faster per frame in this run (18 ms), but it finds about a quarter as many objects per frame (1.35 vs 5.6; many are small or distant, not necessarily correct, since the 5.6 is unchecked for false positives).
- The two engines in parallel give about 80 fps total, so one feed per engine has headroom.

**Neural Engine under nono.** A first native run took 152 ms on `@ne`. Core ML printed `MILCompilerForANE error: failed to compile ANE model ... sandboxExtension ... Bad argument` and fell back. My first version cached the compiled `.mlmodelc` beside the package in `target/models`. The same compiled model from the session temp dir ran in 24 ms, and a copy under `target/models` again ran in 153 ms. So the ANE compiler service can read the temp dir (granted by `pi-ane`) but not the project tree. The loader now compiles into the temp dir on each start (a few seconds). The `E5RT` line is still printed once at start from a different step, but the run is fast. I did not find which step prints it. The `ANECompilerService` `file-read-xattr` denial seen earlier is a likely cause; no rule was added.

**Accuracy on the labeled night cycle, native path**, same labels/tracker/matcher, stride 3, 1200 frames:

| | strict hits | strict false | any-vehicle hits | any-vehicle false |
|---|---:|---:|---:|---:|
| native Core ML fp16 960 | 9/10 | 2 | 9/10 | 2 |
| Python Core ML fp16 960 | 8/10 | 2 | 8/10 | 2 |
| PyTorch fp32 1280 | 9/10 | 5 | 10/10 | 4 |
| YOLOv4-tiny 960 (in repo) | 5/10 | 2 | – | – |

Native and Python differ by one event, which is noise at n=10 (the pipeline differs: per-class NMS, bilinear letterbox). The false events are 119.0 s `-` truck and 197.0 s `+` car, the same as the Python run: tracker double counts, not detector misses. One missed label (196.5 s). Replay speed: 2310 frames (stride 3) in 61 s, about 38 fps including tracking and decode, on `@ne` alone.

Still unmeasured: rain, the two feeds at once through the traffic window, and crowd models (`12o`).

## Both live feeds, daytime (2026-12-21 16:10 JST)

`bb record traffic.edn 120` recorded both cameras at the same time (`target/recordings/live-20261221-0910`, 1280×720, dry, late afternoon, full scramble crowds). Native `coreml-bench`: 120 frames one second apart, conf 0.25, `dump=<dir>` writes the boxes.

| Feed | Detector | p50 | fps | person | car | bus | truck | all/frame |
|---|---|---:|---:|---:|---:|---:|---:|---:|
| ANN | YOLOv4-tiny 640 | 18.0 ms | 55 | 11.2 | 2.4 | 1.0 | 0.1 | 14.8 |
| ANN | YOLO11s fp16 960 @ne | 23.8 ms | 42 | 16.2 | 4.0 | 1.1 | 0.2 | 21.7 |
| FNN | YOLOv4-tiny 640 | 18.0 ms | 55 | 1.1 | 5.1 | 0.6 | 0.3 | 7.2 |
| FNN | YOLO11s fp16 960 @ne | 23.8 ms | 42 | 8.9 | 10.7 | 3.5 | 0.3 | 23.5 |

- **Two engines, two feeds.** One process ran FNN on `@ne` while another ran ANN on `@gpu`, with 200 frames each. They took 23.8 and 26.4 ms, the same as each runs alone. On 40 ANN frames, `@gpu` alone took 26.6 ms and `@ne` 23.7 ms. Both together in one process gave 37.8 + 42.1 fps.
- **The CPU detector does slow the Neural Engine.** With YOLOv4-tiny on the CPU in parallel, `@ne` dropped from 23.8 ms to 28.0 ms p50 (34.7 ms p95). Tiny was barely affected (19.4 ms). Next to `@gpu` (5 ANN frames), tiny and YOLO11s both kept their solo speed: 18.5 and 27.2 ms. Of the pairings measured, GPU+NE and tiny+GPU are clean; tiny+NE costs NE about 4 ms.
- **Spot check of false positives, one overlay per feed** (the frame with the most YOLO11s people). This is not a labeled count.
  - On ANN (street level) both detectors find people. YOLO11s adds the near and middle rows that tiny misses, and drops tiny's false positive on a printed face poster. YOLO11s split one bus into one box; tiny gave two overlapping bus boxes. Neither model reaches the dense far crowd, a few hundred people.
  - On FNN (elevated, people about 15–25 px tall), tiny found 1 person and 5 cars. YOLO11s found 21 people, all on isolated pedestrians in the open middle of the crossing; I saw no false positives. It found nothing inside the dense crowds on the corners. It also found 10 cars, most of them real cars along the top and right roads, though one box in the middle of the lower crossing looks wrong. But it labels the **guard rail on the lower curve as a bus**: one box (about x 735, y 631, 333×85 px at 1280×720) appears at the same place in 44 of 120 frames, confidence 0.38–0.85. In the overlay frame (72) the other three bus boxes are real (white bus, blue bus, a bus at the top left), so one of four is wrong. A fixed mask or minimum-motion rule on that spot would remove it before counting buses on FNN.
- So in daylight YOLO11s is a usable sparse-pedestrian detector on both feeds. Dense crowds still need a density or crowd model (`12o`), as with the rainy still.

**Both feeds through the real traffic processor (replay, stride 3).** With a copy of `traffic.edn` that sets `:model "yolo11s-960-fp16.mlpackage@ne"` on FNN and `...@gpu` on ANN, I ran `replay.main` on the live-20261221-0910 recording, both feeds in parallel (two processes). FNN took 39 s for 1240 frames, ANN 43 s for 1350, about 32 fps each including decode, detection and tracking. FNN alone took 37 s. Totals are not accuracy: there are no daytime labels. FNN counted 11 car, 5 person, 2 bus, 1 truck and 1 motorcycle crossings at the gate in 124 s; ANN has no gate yet. This is not the traffic window itself (no rendering, no live capture), so live latency is still unmeasured.

## Crowd detectors on the daytime recording (`12o`)

Same recording (`live-20261221-0910`), 120 frames one second apart. Person counts per frame, conf 0.25. Counts are detections, not verified people: I checked boxes by eye on a few frames only, there are no labels.

**COCO YOLO11s, full frame vs tiles** (PyTorch on CPU, `target/onnx/tile.py`, frames 10, 40, 70, 100 and 91; tiles overlap 20%, each tile run at 960, boxes merged by overlap):

| Feed | full 960 | full 1280 | 3×2 tiles | 4×3 tiles |
|---|---:|---:|---:|---:|
| ANN | 6–13 | 12–32 | 14–49 | 27–70 |
| FNN | 2–6 | 1–11 | 29–73 | 48–138 |

Tiling finds many more people (FNN frame 91: 3 → 66), and the overlay shows boxes on real pedestrians on the right-hand crowd, but also some on shop fronts and misses in the dense corners. It costs 6–12 inferences per frame (12 tiles at 4×3 would be about 12 × 24 ms ≈ 0.3 s per frame on the Neural Engine, an estimate from the per-call time, not a measurement), so it is slow, not ruled out.

**VisDrone YOLOv8s** (`mshamrai/yolov8s-visdrone`, openrail, 22 MB; trained on drone views, classes pedestrian and people mapped to `:person` with `cv/visdrone-classes`). Exported with Ultralytics `format="coreml", half=True, nms=False`, and it runs in the existing native loader unchanged.

| Feed | Model, engine | p50 | fps | persons/frame | cars/frame |
|---|---|---:|---:|---:|---:|
| FNN | VisDrone 960 @ne | 18.3 ms | 54.5 | 220 | 11.5 |
| FNN | VisDrone 960 @gpu (40 frames) | 25.2 ms | 39.6 | 137 | 7.1 |
| FNN | VisDrone 1280 @ne (40 frames) | 34.8 ms | 28.7 | 164 | 6.5 |
| FNN | VisDrone 1280 @gpu (40 frames) | 39.7 ms | 25.2 | 164 | 6.5 |
| ANN | VisDrone 960 @ne | 17.6 ms | 56.9 | 48 | 2.8 |
| ANN | VisDrone 960 @gpu (40 frames) | 24.9 ms | 40.1 | 6 | 2.5 |

- The `@ne` and `@gpu` rows with different counts use different frame sets: `@ne` ran 120 frames, `@gpu` and the 1280 rows the first 40. Compare engines only within the same frame count. The fastest case, 960 on the Neural Engine, is as quick as YOLOv4-tiny.
- Full-frame PyTorch at 960 gave 350 persons on FNN frame 70 (1280: 425, 1920: 417), against 4–11 for COCO YOLO11s on the same frames. On frame 70 that is 350 against 6 (full 960) or 11 (full 1280) for COCO YOLO11s.
- On the FNN right-hand crowd at frame 70 I zoomed to a 400×300 crop: 95 boxes, almost all on real people. A visible share of people near the top and left of the crop had no box, some boxes overlapped, and boxes are taller than the people. So it is a rough density-grade count, not an exact one, and 960 gives about 18% fewer persons than 1280 on frame 70 (350 vs 425).
- ANN is street-level and crowd-dense: the count jumps from about 5 to 105 during the scramble (per-20-frame means 4.5, 6.8, 67, 105, 91, 16). The overlay at frame 70 puts boxes on foreground people, but also a face on the poster at the top right. Far crowd behind the first rows is still missed.

Not yet done: labeled pedestrian counts (so I cannot give an error rate), rain, a density-map model (CSRNet-style), and RT-DETR.

**VisDrone through the traffic processor (replay, stride 3, both feeds in parallel).** `:detector {:model "visdrone-v8s-960-fp16.mlpackage@ne" :classes :visdrone}` on FNN and `@gpu` on ANN. ANN took 75 s for 1350 frames. **FNN took 419 s for 1240 frames, about 3 fps, against 39 s with YOLO11s.** FNN averaged 207 persons per frame (max 429), and `coreml-bench` shows detection itself at 18 ms per frame, so the time is not in the detector. The tracker matches every object against every track and sorts the candidates, which grows with the square of the object count. I did not profile it, so that is the likely cause, not a measurement. At that speed, tracking every pedestrian on FNN cannot run live. Vehicles only (a handful per frame) are not affected.

The 855 + 309 person crossings on FNN are not counts of people: a track that jumps between neighbours in a crowd crosses the gate repeatedly. Person gate counts need either a vehicle-only tracker with a separate crowd density per zone, or a tracker that handles hundreds of objects, and a labeled check.

### Tracker with hundreds of objects (`4p9`)

`bb run tracker-bench traffic.edn fnn out.edn` replays recorded observations through `traffic/advance` alone (the 1240-frame FNN VisDrone file, 223 objects per frame, up to 429).

| Tracker | `advance` total | per frame p50 / p95 / max |
|---|---:|---:|
| before: every object against every track, sorted | 158 s | 56 / 319 / 493 ms |
| grid of track discs, cell 0.05 | 21.0 s | 7.8 / 111 / 154 ms |
| grid, cell 0.2 (kept) | 11.7 s | 4.3 / 11.6 / 138 ms |

- **Same result.** With the old tie rule fixed to "lower id", the old and new trackers had identical track ids, centres and times on all 1240 frames (checked frame by frame in a throwaway diff). Before that, two objects with exactly equal distances went to whichever the sort returned first; the totals shifted from 855/309 to 896/327 person crossings only because of that tie rule. It is a behaviour change for ties, and `traffic-test` now pins it.
- **Cell size.** A bigger cell wins because building the grid costs more than scanning a few extra candidates: at 0.05 a track lands in about 4 cells (10 171 entries for 488 tracks); at 0.2, in about 3 (1 513 entries). I tried 0.05, 0.1 and 0.2 only.
- **Still slow once in a while.** The max frame stays at about 140 ms. I did not find out why; a likely suspect is a frame where many tracks expire at once, not measured.
- **Whole processor** (`bb run processor-bench`, detector plus tracker plus record file, per quarter of 1200 frames, FNN VisDrone @ne): 29 / 42 / 40 / 30 ms per frame, against 33 / 56 / 54 / 38 ms before the grid. Writing the record file adds about 1 ms. Detection is 19 ms of that, so the rest (decode, `prepare`, tracker, shapes) is now 10–23 ms.
- **Replay speed.** FNN with VisDrone dropped from 419 s to 77 s (ANN in parallel: 46 s), against 39 s with YOLO11s. The 1240 processed frames span 124 s of video (stride 3 of a 30 fps feed, 10 processed frames per second), so 77 s is about 16 processed frames per second, faster than real time at that rate. That includes decoding every frame, and it is not a live measurement.
- The person crossing counts (896 / 327) are still not people counts: tracks jump between neighbours in a crowd.

## Density model: DM-Count (`12o`)

`mlboydaisuke/DM-Count-Crowd-OpenVINO` `dmcount.onnx` (86 MB, MIT, sha256 `3e5a6c65…d96197`; DM-Count VGG19 trained on UCF-QNRF). Input `[1,3,512,512]` RGB, ImageNet-normalized; output `[1,1,64,64]`, and the sum of the map is the count. It is not in the repo or wired into the native loader; I ran it from Python with onnxruntime (`target/onnx/dm*.py`) on the same recording (`live-20261221-0910`). The question was whether it counts the crowds the detectors miss.

**Speed (one 512×512 tile).** CPU 629 ms (measured, p50 of 8). onnxruntime's CoreML provider on the Neural Engine 24 ms (GPU 48 ms), with the same sum as the CPU run (155.3 vs 155.3). 45 of 47 nodes go to Core ML. A 1280×720 frame needs 6 tiles at full size, 4 at 0.75 scale, 2 at 0.5. At 0.75 scale that is about 100 ms of inference per frame on the Neural Engine (4 × 24 ms, estimated; measured 0.18–0.22 s per frame including Python decode and tiling).

**The count depends strongly on the input scale.** Same frames, tiles of the frame resized by the factor shown, density summed:

| Frame | VisDrone boxes | whole frame squeezed to 512 | tiles ×1.0 | ×0.75 | ×0.5 |
|---|---:|---:|---:|---:|---:|
| FNN 10 | 107 | 174 | 388 | 308 | 217 |
| FNN 40 | 350 | 161 | 497 | 377 | 269 |
| FNN 70 | 350 | 144 | 438 | 374 | 249 |
| FNN 100 | 138 | 155 | 322 | 280 | 201 |
| ANN 10 | 4 | 110 | 214 | 175 | 112 |
| ANN 40 | 7 | 94 | 191 | 153 | 101 |
| ANN 70 | 106 | 266 | 396 | 342 | 280 |
| ANN 100 | 42 | 96 | 181 | 149 | 92 |

The same frame gives 1.5–2× different totals depending on scale, and squeezing the whole frame (the obvious cheap use) gives the lowest and flattest numbers. I have no labeled count, so I do not know which scale is right. The model was trained on photos with people roughly 10–50 px tall; people here are 15–25 px (FNN) and bigger near the ANN camera, so the scale that matches may differ by camera.

**Against the VisDrone detector** (24 frames, 5 s apart, scale 0.75, 4×3 cells per frame):

| Feed | DM total mean | VisDrone total mean | correlation of totals | per-cell correlation | frame-to-frame change in DM total |
|---|---:|---:|---:|---:|---:|
| FNN | 336 | 221 | 0.77 | 0.84 | 9% |
| ANN | 206 | 49 | 0.87 | 0.31 | 13% |

- On FNN the two agree on where the crowd is (cell correlation 0.84) and DM counts about 50% more. In the right-hand crop of frame 70 (400×300 px) DM says 132 (×1.0) or 108 (×0.75) against VisDrone's 93. I looked at the zoomed crop and could not count it myself with any confidence, so I cannot say which is closer.
- On ANN the totals follow each other (0.87) but cells do not (0.31). In cells where VisDrone found at most 10 people, DM found 14 on average. The heatmap puts the density in the packed far crowd, which VisDrone does not detect and which a human can see is full of people, so DM is likely counting people that VisDrone misses. In cells where VisDrone found 40 or more, DM gave 31 against VisDrone's 42, a small undercount near the camera. Both statements need labels to confirm.
- On ANN it also puts density on the faces of the billboard and the poster (a few points), small next to the total but not zero. On FNN the corrected heatmap overlay (frame 70) puts the blobs on pedestrians and crowded sidewalks; I saw no obvious false regions, but I looked at one frame.

**What this settles.** A density map gives a stable per-zone crowd number on both feeds, quickly and with no tracker, and it sees the far ANN crowd that the detectors do not. It does not give a trustworthy absolute count yet: the scale sensitivity alone is about a factor of two.

**Not done:** labeled counts for even a few frames (needs a person to annotate: that sets the scale and the error), converting DM-Count to a native Core ML package, other density models (CLIP-EBC, P2PNet), rain.


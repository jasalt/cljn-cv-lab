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

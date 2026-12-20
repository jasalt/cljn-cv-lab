# FNN far-left crossing: one night cycle

`fixture-1/fnn.ts`, 1280×720, 30 fps, 2026-12-21 around 03:22 JST. The zone follows the zebra stripes. The gate runs left to right from (259,252) to (507,204); positive is towards the intersection. Crop at 180 s:

![FNN crosswalk with violet boundary and yellow gate](../img/fnn-night-gate.jpg)

The geometry was checked by eye on the crop above. The FNN logo was not visible in this night recording; the mask in `traffic.edn` was checked against the FNN still, where the logo sits at x 0.966–0.993, y 0.923–0.974 inside the mask. [ANN is off-air in this recording, so it cannot be used for calibration or timing](2026-12-20-detector-fixture-1.md).

## Manual labels

One reviewer, one pass. The clip window is [107.6, 227.6) s, which is one 120 s signal period: the green light at lower left is on 0–15.6 s, 107.6–135.7 s and from 227.6 s. Each event was read from frames at 0.5 s steps around the crossing, using where the vehicle's rear or front meets the yellow gate. Times are good to about ±0.3 s. I scanned a 100 ms strip along the gate for missed vehicles; it showed nothing extra, but the label set is not independently double-checked.

| Direction | Class | Crossing time (s) |
|---|---|---|
| Positive (towards camera) | car | 112.2 (taxi), 114.2 (white car) |
| Negative (away) | car | 118.0, 126.0, 140.1, 196.5, 198.8, 204.4 |
| Negative | box truck | 122.2, 206.8 |

No pedestrian crossed the gate. A black car and a pedestrian near the gate's left end at 197–198 s did not cross it. These are local labels only.

## Replay results

YOLOv4-tiny, confidence 0.25, every third frame, tracker empty at the cycle start. A detected crossing is a **hit** when the class and direction match a label within 1 s, each label used once. These are crossing metrics, not frame-level recall.

| Width | Hits / 10 | False events | Missed |
|---|---:|---:|---|
| 416 | 0 | 0 | all |
| 640 | 1 | 4 | 9 |
| 960 | 5 | 2 | 5 |

- **640:** the only hit is the car at 204.8 s. Three of the four false events are cars labelled `person` at 118.4, 140.3 and 197.9 s, in the right place and direction but the wrong class. The fourth is a spurious incoming car at 197.9 s. Ignoring class, 640 would score 4 hits and 1 false.
- **960:** misses are the white car at 114.2 s, both trucks, the car at 140.1 s and the car at 198.8 s. False events are a second incoming car at 112.3 s and an incoming car at 198.5 s.
- Neither truck was counted at any width. Even 960 is unsuitable for verified counts. The live default is unchanged pending daytime fixtures and a better detector.

To repeat with the local recording, set `:fnn :detector :size` to 13, 20 or 30 in a copy of `traffic.edn` (units of 32 px). The line selection assumes the same uninterrupted 30 fps source and stride 3.

```sh
bb run replay.main config.edn fnn target/recordings/fixture-1/fnn.ts target/all.edn 3 2310
head -n 2276 target/all.edn | tail -n 1200 > target/cycle.edn
bb run replay.main config.edn fnn target/cycle.edn
```

## Separate rain stress check (not part of the cycle)

The [supplied rainy FNN still](../img/multicam-fnn-0s.jpg) shows dense umbrella queues and a white advertising truck. Resized to 1280×720 and encoded as a single MJPEG frame, YOLOv4-tiny at 0.25 found 0, 0, 0, 1 and 0 people at widths 416, 640, 960, 1280 and 1600 respectively. At 1280 the truck was labeled **bus** (0.499); the truck-class boxes at 960, 1280 and 1600 were elsewhere.

A second check used nine overlapping 640×360 MJPEG crops starting at x = 0/320/640 and y = 0/180/360. At widths 416/640/960 the raw person detections summed to 0/3/1 across all crops, before deduplication. At 640 the central crop still labeled the truck as a bus (0.344). Neither increased width nor nine passes recovered the crowd. This single image rejects those settings as a solution for this scene, not as a general model comparison.

## Full YOLOv4 on the same cycle

Same labels, config, stride and matching rule. Weights and cfg: AlexeyAB darknet `yolov4.cfg` at the pinned commit and the `darknet_yolo_v4_pre` release `yolov4.weights` (257 MB). Tried by pointing `CVLAB_MODELS` at a directory whose `yolov4-tiny.*` names link to the full files; no code change, and the repository default is still the tiny model.

| Detector, width | Hits / 10 | False events | Missed |
|---|---:|---:|---|
| tiny 640 | 1 | 4 | 9 |
| tiny 960 | 5 | 2 | 5 |
| YOLOv4 640 | 8 | 3 | 114.2 s car, 122.2 s truck |
| YOLOv4 960 | 9 | 2 | 114.2 s car |

- Of the three YOLOv4-640 false events, two come from one taxi at 111.1 and 111.9 s, a car track and then a `person` track. One is a car at 207.7 s that duplicates the truck. At 960, one false event is the same taxi again at 112.9 s and the other is the truck also reported as a bus at 207.5 s. So the false events here are track splits and class flips on correctly seen vehicles, not phantom vehicles.
- Cost: the two full-night replays (2310 frames each, every third frame) ran concurrently with each other on the M1 Pro and took roughly 10 and 20 minutes. That is about 0.25 s and 0.5 s per processed frame and about 4 and 2 fps per feed, not real time. Not measured in isolation.
- **Crowds are still not detected.** On the rainy still, full YOLOv4 found 2 people at widths 640 and 960 and none at 1280. On four native-resolution crops of the umbrella crowd it found 0–1. A different model family or a density estimator is required for pedestrian counts, not a bigger Darknet.
- This is one cycle with 10 labeled events. It shows the model is much better for vehicles, not what accuracy to expect in daylight or rain.

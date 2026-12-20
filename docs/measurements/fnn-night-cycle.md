# FNN far-left crossing: one night cycle

`fixture-1/fnn.ts`, 1280×720, 30 fps, 2026-12-21 around 03:22 JST. The zone follows the zebra stripes. The gate runs left to right from (259,252) to (507,204); positive is towards the intersection. Crop at 180 s:

![FNN crosswalk with violet boundary and yellow gate](../img/fnn-night-gate.jpg)

The FNN logo in the rainy still is outside the zone; it was not visible in this night view. Keep the existing mask for broadcasts with that logo. ANN's live banner and logo masks fit the supplied ANN still, not its off-air montage. [Do not use this pair for calibration or timing](2026-12-20-detector-fixture-1.md).

## Manual labels

Use the lower foreground signal's successive green onsets, [107.6, 227.6) s from clip start. Inspected approach frames and a time strip sampling the gate every 100 ms, then checked vehicle passages in closer crops. Approximate times in seconds, using the bottom of the vehicle rather than its roof:

| Direction | Class | Crossings |
|---|---|---|
| Positive | car | 111.3, 112.3 |
| Negative | car | 118.2, 126.4, 140.3, 197.2, 199.3, 204.9 |
| Negative | box truck | 122.5, 207.5 |

No pedestrians crossed the gate. These are local labels, not identities or correspondences to ANN. The outbound box trucks cannot establish the advertising truck's delay.

## Replay results

YOLOv4-tiny, confidence 0.25, every third frame. Count a hit once per manual event with matching class and direction within one second. These are **crossing** metrics, not frame-level detector recall. The tracker starts empty at the cycle boundary.

| Width | Cars + / − | Trucks − | People − | Hits / 10 | False events | Total minus truth |
|---|---:|---:|---:|---:|---:|---:|
| 416 | 0 / 0 | 0 | 0 | 0 | 0 | −10 |
| 640 | 1 / 1 | 0 | 3 | 1 | 4 | −5 |
| 960 | 3 / 4 | 0 | 0 | 6 | 1 | −3 |

At 640 only the outbound car at 204.8 s matched. The apparent pedestrians at 118.4, 140.3 and 197.9 s coincide with outbound cars. At 960 both incoming cars matched, but a spurious incoming event at 198.5 s occurred during outbound traffic. Neither truck was counted at any width. Even 960 is unsuitable for verified counts here. Keep the live default unchanged pending daytime and throughput measurements.

To repeat with the local recording, set `:fnn :detector :size` to 13, 20 or 30 in a copy of `traffic.edn` (units of 32 px). The line selection assumes the same uninterrupted 30 fps source and stride 3.

```sh
bb run replay.main config.edn fnn target/recordings/fixture-1/fnn.ts target/all.edn 3 2310
head -n 2276 target/all.edn | tail -n 1200 > target/cycle.edn
bb run replay.main config.edn fnn target/cycle.edn
```

## Separate rain stress check (not part of the cycle)

The [supplied rainy FNN still](../img/multicam-fnn-0s.jpg) shows dense umbrella queues and a white advertising truck. Resized to 1280×720 and encoded as a single MJPEG frame, YOLOv4-tiny at 0.25 found 0, 0, 0, 1 and 0 people at widths 416, 640, 960, 1280 and 1600 respectively. At 1280 the truck was labeled **bus** (0.499); the truck-class boxes at 960, 1280 and 1600 were elsewhere.

A second check used nine overlapping 640×360 MJPEG crops starting at x = 0/320/640 and y = 0/180/360. At widths 416/640/960 the raw person detections summed to 0/3/1 across all crops, before deduplication. At 640 the central crop still labeled the truck as a bus (0.344). Neither increased width nor nine passes recovered the crowd. This single image rejects those settings as a solution for this scene, not as a general model comparison.

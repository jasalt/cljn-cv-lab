# Detector benchmark: fixture-1 (night)

- Recording: `bb record traffic.edn 360`, 2026-12-20 18:20 UTC (03:20 JST). Both feeds are 1280×720 at 30 fps. Only FNN shows live night traffic. Recordings stay local.
- **Reject this pair for synchronization, calibration and matching.** ANN displays `次のライブ配信までお待ちください` (“Please wait for the next live broadcast”). Sampling every 20 s from 10 s shows a repeating montage of Shibuya, nature, highways and the bay. Even the crowded Shibuya shots are not concurrent. ANN counts below describe detector workload only. Do not interpret cross-correlation peaks from this pair as delay.
- Machine: Apple M1 Pro (8 cores), OpenCV 4.13.0 CPU dnn, YOLOv4-tiny COCO, confidence 0.25.
- Command: `bb run traffic-bench fnn.ts ann.ts 20` takes 20 frames per feed, 1 s apart.

```
opencv 4.13.0 · 20 frames per feed, 1 s apart
fnn  width  320  p50    7.4 ms  p95    8.4 ms  objects/frame  0.30  {:car 6}
ann  width  320  p50    7.4 ms  p95    8.6 ms  objects/frame  4.00  {:bus 2, :car 16, :person 61, :truck 1}
fnn  width  416  p50    9.9 ms  p95   19.3 ms  objects/frame  0.35  {:car 7}
ann  width  416  p50   10.3 ms  p95   11.2 ms  objects/frame  4.85  {:bus 3, :car 22, :person 68, :truck 4}
fnn  width  640  p50   18.0 ms  p95   29.6 ms  objects/frame  0.85  {:car 14, :person 2, :truck 1}
ann  width  640  p50   18.2 ms  p95   19.6 ms  objects/frame  7.35  {:bus 5, :car 24, :person 113, :truck 5}
fnn  width  960  p50   30.6 ms  p95   63.6 ms  objects/frame  1.85  {:car 27, :motorcycle 1, :person 9}
ann  width  960  p50   30.3 ms  p95   31.3 ms  objects/frame 12.70  {:bicycle 1, :bus 2, :car 22, :person 225, :truck 4}
both width  416  fnn 50.90 fps p95   21.0 ms · ann 50.80 fps p95   21.0 ms
both width  640  fnn 27.80 fps p95   38.4 ms · ann 27.80 fps p95   38.3 ms
```

A separate five-frame-per-feed run reported 0.44 GB peak footprint (0.49 GB maximum RSS) with retained frames and one shared network.

## Reading

- **Shared-network baseline.** At width 640 two workers each achieved about 28 inferences/s on retained frames. The 38 ms p95 includes mutex wait and detection, not live capture or display latency. Separate networks were not benchmarked.
- **Object count rises sharply with width, especially for the elevated FNN view.** FNN finds 0.30 objects per frame at width 320 and 1.85 at width 960. At night FNN pedestrians are tiny: 640 finds almost none, while 960 starts to find them. ANN pedestrians go from 61 to 225 detections. Detection counts are not recall: recall still needs the annotated cycle (`xl5.1.2`).
- **Default width.** At width 960 the single-worker median was 30 ms. Two-feed performance at this width remains unmeasured. The night scene alone can't settle this. Daytime crowds (`xl5.1.5`) and annotations decide it.

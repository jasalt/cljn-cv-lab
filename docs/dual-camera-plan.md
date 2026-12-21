# Shibuya traffic demo — dual-camera implementation plan

Build a **separate Qt executable**, `traffic.main` (`cvlab.qt.traffic`), not a mode of the existing OpenCV lab. Keep `qt.main`, its release bundle, REPL hooks and `imgui.main` functional. Upgrade shared callers when an API changes; no new ImGui traffic UI. Register the new executable and offscreen test in `bb/targets.edn` with `:flavour :qt`. Keep analysis toolkit-free (`bb check:boundary`).

## Inputs and constraints

[FNN — elevated primary](https://www.youtube.com/watch?v=dfVK7ld38Ys)

![FNN](img/multicam-fnn-0s.jpg)

[ANN — street-level secondary](https://www.youtube.com/watch?v=5B4LmH4JbnY)

![ANN](img/multicam-annnewsch-20s.jpg)

FNN sees the crosswalks and approaches. ANN shows vehicle sides but people and vehicles hide one another's ground contact points. The white advertising truck is a candidate common event, not proof of a fixed delay. Rain, umbrellas, reflections, camera movement and broadcast graphics are normal inputs. Neither feed has a clock. Ignore the FNN lower-right logo, ANN lower-right logo and ANN upper-left LIVE banner using normalized per-camera polygons in `traffic.edn`. Reject detections whose centers fall inside a mask before tracking, counting or synchronization. Recheck masks after broadcast layout changes.

## Implementation order and acceptance criteria

### 0 — Measure before promising counts

Record several minutes of both feeds concurrently with yt-dlp/FFmpeg. Save each recording's actual start time, resolution and media time origin. Keep video local. Annotate at least one full traffic cycle per view; include a crowded crossing and challenging weather. Compare YOLOv4-tiny at several input widths for recall, false positives and crossing-count error by class and region. Measure processed FPS, frame age and memory with both feeds active, not just displayed FPS.

Keep YOLO replaceable. If crowd recall or track continuity is poor, report zone occupancy and directional flow estimates, not unique pedestrian totals. A screenshot cannot establish accuracy. Preserve timestamped detection fixtures from the first run for deterministic regression tests.

### 1 — Independent contexts and a bounded live path

`engine/make` owns state, worker generation, pipeline, process hook, display slot, current frame, FPS window and coalesced wake-up. Preserve the default context and existing arities for lab clients. Amend the [engine ADR](adr/2026-12-19-frame-engine.md) with the ownership changes.

```text
per live source: continuously read → latest raw frame → inference → local observations
                                                            └→ latest display frame → Qt
per camera: bounded observation history → alignment → delayed vehicle matches
```

Only live inputs opt into continuous capture. Drop superseded raw frames **before** inference as well as display frames after inference. Keep looped files and synthetic inputs paced. Release each displaced Mat once; never put native handles in observation history. A stalled reader must not block another source or Qt. Test independent start, failure, reconnect, cancellation and shutdown with slow processing and handle/source counts. Bound resolver and backend waits before unattended use.

Stamp each successful read before inference with camera, generation, frame ID, common monotonic acquisition milliseconds and optional `CAP_PROP_POS_MSEC`. Media time is diagnostic unless monotonic and mapped to a common origin; never compare independent stream positions directly. For replay use recorded timestamps, not CPU speed. Invalidate prior history, tracks and sync on reconnect, timestamp reset or discontinuity. Re-resolve expired URLs; manual reconnect first, bounded automatic retry later.

**Inference decision:** start with the existing mutex-protected network per model directory. Separate networks permit concurrent forward passes but duplicate weights and working buffers, increase startup time and can oversubscribe CPU threads or GPU memory. Benchmark on the target machine before changing ownership. If serialization causes unacceptable frame age, compare one network per camera with controlled thread counts. Do not copy a `cv::dnn::Net` and assume independent state.

### 2 — Useful FNN analytics before fusion

Extend `pipeline/run` to return `:objects` alongside `:frame` and `:shapes` from the same detector pass. Preserve class, confidence and pixel bounds. `cvlab.traffic` owns worker-side tracking, bounded history and counting; `cvlab.scene` remains drawing commands only. Run analytics before display drops. Append one observation per EDN line to a distinct optional `:record` path per camera. Replay by reducing `traffic/advance` over the parsed observations. No SQLite or separate world/history service.

Use normalized centers for class-gated nearest-neighbor association with elapsed-time velocity prediction, one match per detection and expiry after gaps. Use bottom-center anchors for ground geometry. Count current polygon occupancy separately from cumulative directed finite-line crossings. Count once per local track per gate; test jitter, reversal, gaps and ID changes against annotations. Add SORT/ByteTrack only if measured errors justify it.

Start with two Qt canvases, status lines, reconnect controls and overlays for tracks, gates and masks. Share `qt.canvas`, `view-model/frame-scene` and `scene/fit`; use `:polyline` and `:text` for a later projected view. Defer dashboards, tabs and calibration widgets until the analysis is credible.

### 3 — One spatial transform, with a validity check

Use the **FNN image as the reference plane**, not a metric map. Save a clean reference image per camera (`:reference`) at processing resolution. Supply top-level `:pairs` as `[ann-x ann-y fnn-x fnn-y]` rows in those pixels. Use at least four spread-out non-collinear road landmarks, preferably more, reserving independent points for validation. Start with configuration files; for interactive selection invert `scene/fit` and reject clicks in letterboxing. The live window's Pairs tab now does this: pairs are clicked on stills of the two feeds, saved with `:offset-ms` to `<config>.scene.edn`, and fused live. The fit is least squares; the tab reports the held-out error of each pair against the 35 px match gate and names the worst pair only from 8 pairs, because with 5 a single bad pair bent every fit in testing. `:reference` is still set by hand.

Fit ANN → FNN using native `findHomography` with RANSAC and return nine doubles. Apply the matrix in jank (`cvlab.fusion`); reject invalid denominators. Draw gates in FNN, not separately calibrated world coordinates. Only add FNN → map if physical distances are needed. Do not report pixels as metres.

Periodically compare each view to its own reference using ORB and RANSAC. Insufficient inliers, changed dimensions or excessive displacement mean uncalibrated: stop fusion, signal the problem and require a valid reference before resuming. Invalidate affected history and suspend location-dependent counts when the view changes. Consider automatic re-anchoring only after testing real pans and zooms. Verify held-out projection errors are smaller than the association gate across the usable overlap.

### 4 — One delayed timeline

Start with `:offset-ms 20000`: ANN arrives later, so subtract the offset from ANN acquisition time. Buffer 90 seconds of metadata, not frames. Keep live local counts independent. Analyze at the latest mutually available time; never add delayed matches back into local counters.

For automatic mode omit the manual offset and configure corresponding physical zones in both cameras. Cross-correlate per-second mean counts within 10–30 seconds, narrower than a traffic cycle. Exclude missing bins; reject flat, sparse or ambiguous peaks. Show offset and lock quality. Recheck after drift and reconnect. Test injected delays, missing data and repeated cycles. A one-second estimate is coarse: at 10 m/s even 100 ms means 1 m of motion. Validate against distinctive vehicles before treating pairs as verified; add trajectory or signal refinement only if needed. No clock OCR.

### 5 — Stop at buses and trucks until validated

Gate one-to-one candidates by class, aligned time and projected distance. Prefer FNN position and ANN classification evidence. A matched pair is not a new crossing. Measure precision, missed matches and duplicate events against hand-labeled pairs; reject stale, uncalibrated or uncertain inputs. Do not promote candidate matches to persistent global IDs or verified statistics without measured accuracy. Defer ordinary vehicles, route inference, appearance models, historical aggregates and advanced crowd analysis until justified.

## Validation

Run `bb test core qt`, `bb build qt.main` and `bb build traffic.main` inside `nix develop`; also exercise existing ImGui tests on Linux when shared APIs change. Tests with patterns and synthetic observations cover mechanics, not field accuracy. Keep the starter configuration local-only until real reference frames, corresponding zones and landmarks have been validated.

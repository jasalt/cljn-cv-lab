# cljn-cv-lab — Multi-camera scene analysis

## 1. Objective

Extend [cljn-cv-lab](https://github.com/jasalt/cljn-cv-lab/) from a single-camera OpenCV processing pipeline into a multi-camera scene analyzer capable of producing a unified representation of Shibuya Crossing from independently streamed, unsynchronized video feeds.


Camera 1 (side view) https://www.youtube.com/watch?v=5B4LmH4JbnY:
![Camera 1](./img/multicam-annnewsch-20s.jpg)

Camera 2 (top view) https://www.youtube.com/watch?v=dfVK7ld38Ys:
![Camera 2](./img/multicam-fnn-0s.jpg)

Cameras may pan/zoom at times, screenshots are from the live feed. Camera 1 includes better audio feed (unused for now).

Target capabilities:

- Concurrent processing of multiple video sources.
- Automatic estimation and compensation of fluctuating stream delays.
- Common bird's-eye representation of the intersection.
- Cross-camera object matching and classification.
- Current and cumulative pedestrian and vehicle statistics by type, direction and route.
- Live provisional statistics and delayed, cross-camera-verified statistics.

Retain the existing **ClojureNative (jank) + native OpenCV + YOLOv4-tiny + interchangeable Qt/ImGui** architecture.

## 2. Architecture

```text
     FNN stream                         ANN stream
     Elevated view                      Street-level view
          │                                    │
     Source worker                        Source worker
          │                                    │
     YOLOv4-tiny                          YOLOv4-tiny
          │                                    │
     Local tracker                        Local tracker
          │                                    │
     Observation buffer                   Observation buffer
          │                                    │
          └────────────────┬───────────────────┘
                           │
                  Temporal synchronization
                           │
                  Ground-plane projection
                           │
                  Cross-camera association
                           │
                    Global scene state
                           │
             ┌─────────────┼─────────────┐
             │             │             │
          Analytics    Visualization   Persistence
             │             │             │
          Counters     Qt / ImGui     EDN / SQLite
```

The fundamental architectural change is to separate **frame processing**, **observation processing** and **scene analysis**.

Video frames remain camera-local. Timestamped observations become the interface between individual cameras and the shared scene analyzer.

## 3. Integration with existing codebase

The current repository already provides suitable foundations: native `cv::Mat` handles, a configurable pipeline, worker-based frame processing, structured object detections and GUI-independent scene rendering.

### Proposed namespace layout

| Namespace | Responsibility | Change |
|---|---|---|
| `cvlab.vision` | OpenCV bindings, YOLO detection, geometric transformations | Extend |
| `cvlab.pipeline` | Configurable per-camera processing pipeline | Extend |
| `cvlab.engine` | Camera worker lifecycle and frame delivery | Generalize |
| `cvlab.tracking` | Local object IDs, trajectories, velocity | New |
| `cvlab.history` | Bounded timestamped observation buffers | New |
| `cvlab.sync` | Stream delay estimation and temporal alignment | New |
| `cvlab.calibration` | Homographies, reference points, camera coverage | New |
| `cvlab.fusion` | Cross-camera association and global tracks | New |
| `cvlab.analytics` | Counting gates, zones, routes, statistics | New |
| `cvlab.world` | Unified intersection state | New |
| `cvlab.scene` | Camera overlays and bird's-eye rendering data | Extend |
| `cvlab.view-model` | Camera status, analysis controls and statistics | Extend |
| `cvlab.qt.*` / `cvlab.imgui.*` | Multi-camera presentation | Extend |

Keep computationally expensive OpenCV operations in `native/cvlab/`. Keep orchestration, configuration, state transitions and analytics in jank.

Preserve the existing GUI-independent core and `bb check:boundary` constraint.

## 4. Core data model

Use ordinary Clojure data structures for observations and scene state. Avoid passing native image handles through the analysis layer.

### Camera observation

```clojure
{:camera       :fnn
 :timestamp-ms 1780000020123
 :frame-id     1842
 :objects
 [{:local-id   42
   :class      :truck
   :confidence 0.94
   :bbox       [678 310 184 173]
   :anchor     [770 483]
   :velocity   [12.4 8.2]}]}
```

### Global scene object

```clojure
{:id          1024
 :class       :truck
 :position    [32.4 18.6]   ;; ground-plane meters
 :velocity    [7.2 4.1]     ;; meters/second
 :sources     {:fnn 42 :ann 156}
 :status      :confirmed
 :first-seen  1780000012000
 :last-seen   1780000020123}
```

### Scene configuration

```clojure
{:cameras
 {:fnn {:role :primary
        :source "..."
        :calibration "fnn.edn"}

  :ann {:role :secondary
        :source "..."
        :calibration "ann.edn"
        :initial-delay-ms 20000}}

 :sync {:history-ms 90000
        :search-ms [10000 30000]
        :update-ms 5000}

 :gates
 [{:id :central-crosswalk
   :line [[20 15] [20 25]]
   :classes #{:person}}

  {:id :north-road
   :line [[10 5] [25 5]]
   :classes #{:car :bus :truck :motorcycle}}]}
```

Store camera-specific calibration separately from shared physical scene configuration.

## 5. Key architectural decisions

### 5.1 Independent camera workers

Generalize the existing single-worker `cvlab.engine` into multiple independently managed camera contexts.

Each camera owns:

- Video source and worker lifecycle.
- Pipeline configuration and detector state.
- Latest display frame.
- Local tracker state.
- Timestamped observation history.
- FPS, latency and connection status.

A stalled or disconnected camera must not block other cameras or the UI. Ensure native DNN instances are independently owned or inference is explicitly serialized.

### 5.2 Observation-based synchronization

Maintain a rolling 60–120-second history of detection metadata rather than uncompressed video frames.

Estimate stream offsets using a combination of:

1. Traffic-light state transitions.
2. Cross-correlation of traffic activity in corresponding physical regions.
3. Distinctive vehicle trajectories for fine alignment.

```text
FNN observation time:   12:00:00.000
ANN observation time:   12:00:20.350
Estimated offset:             20.350 s
```

Use source timestamps where reliable; otherwise timestamp frames at acquisition using a common monotonic clock. Maintain offset confidence and re-estimate following reconnects or discontinuities.

### 5.3 Shared ground-plane coordinates

Manually calibrate each fixed camera against a common overhead reference map using corresponding street-level landmarks.

Use OpenCV:

- `cv::findHomography`
- `cv::perspectiveTransform`
- `cv::warpPerspective` for optional visualization

Project object ground-contact estimates into common map coordinates.

```text
FNN pixel coordinates ── H₁ ──┐
                               ├── World coordinates (x, y)
ANN pixel coordinates ── H₂ ──┘
```

Define counting gates, pedestrian crossings, traffic lanes and regions of interest once in world coordinates rather than separately per camera.

### 5.4 Cross-camera fusion

Associate temporally aligned observations using a weighted matching cost:

```text
cost = position difference
     + velocity difference
     + heading difference
     + classification disagreement
     + optional appearance difference
```

Use gated one-to-one assignment, initially based on geometry and motion, with persistent global IDs across time.

Prefer:

- **FNN** for ground position, trajectory and pedestrian coverage.
- **ANN** for vehicle classification and complementary visibility.

For dense pedestrian crowds, use region-based occupancy and directional flow estimates rather than requiring reliable individual cross-camera matching.

### 5.5 Provisional and confirmed timelines

Maintain two representations of scene state:

| Timeline | Purpose |
|---|---|
| Live | Latest primary-camera observations and provisional statistics |
| Confirmed | Temporally aligned, fused multi-camera observations |

Late observations update historical records instead of incrementing counters again. When synchronization confidence is insufficient, continue single-camera analysis rather than forcing unreliable matches.

---

## 6. Phased implementation plan

### Phase 1 — Single-camera tracking and analytics

Build on existing YOLOv4-tiny detections.

- Introduce persistent local tracking IDs using centroid/IoU matching, later SORT or ByteTrack.
- Maintain position history, velocity and direction.
- Implement configurable polygon zones and directional counting gates.
- Separate current occupancy from cumulative crossing events.

**Deliverable:** Single-camera pedestrian and vehicle counter with trajectories and directional statistics.

### Phase 2 — Multi-source engine

- Refactor engine singleton state into per-camera contexts.
- Support independent pipelines and concurrent source workers.
- Add side-by-side camera views.
- Implement bounded observation histories.
- Record and replay timestamped detections for deterministic development.

**Deliverable:** Two independently operating video analyzers within one application.

### Phase 3 — Spatial calibration

- Implement interactive reference-point selection.
- Persist camera calibration as EDN.
- Add native OpenCV homography operations.
- Render projected detections on a shared bird's-eye canvas.
- Visualize calibration error and camera coverage.

**Deliverable:** Both camera feeds projected onto the same intersection map.

### Phase 4 — Temporal synchronization

- Introduce manually configurable stream offsets.
- Implement automatic traffic-activity cross-correlation.
- Refine offsets using corresponding vehicle movements and signal transitions.
- Display estimated delay, confidence and synchronization status.
- Handle drift, buffering and reconnects.

**Deliverable:** Automatically time-aligned observations from independently delayed streams.

### Phase 5 — Multi-camera object fusion

- Associate projected vehicle trajectories across cameras.
- Introduce persistent global object IDs.
- Fuse position and classification estimates.
- Suppress duplicate counting.
- Implement provisional and confirmed scene timelines.

Start with buses and trucks, then ordinary vehicles and bicycles.

**Deliverable:** Unified vehicle representation with cross-camera-verified statistics.

### Phase 6 — Full scene analytics

- Add intersection entry/exit and turning-route recognition.
- Implement pedestrian density and directional flow estimation.
- Introduce traffic-light phase and crossing-cycle analysis.
- Persist historical events and aggregate statistics.
- Add detector alternatives and optional appearance-based matching.

**Deliverable:** Continuous multi-camera intersection analyzer with live and historical statistics.

## 7. Target application layout

```text
┌─────────────────────────────────────────────────────────────┐
│ Shibuya Scene Analyzer            SYNC: 20.35s   ● Locked  │
├──────────────────────────────┬──────────────────────────────┤
│ FNN · Primary                │ ANN · Secondary              │
│                              │                              │
│        Camera view           │        Camera view           │
│      + bounding boxes        │      + bounding boxes        │
│      + local tracks          │      + local tracks          │
│                              │                              │
├──────────────────────────────┼──────────────────────────────┤
│ Shared bird's-eye view       │ Statistics                   │
│                              │                              │
│           ╲   ╱              │ Type         Now     Total   │
│            ╲ ╱               │ Pedestrians  342     28341   │
│        ─────╳─────           │ Cars          14      4281   │
│            ╱ ╲               │ Buses          3       328   │
│           ╱   ╲              │ Trucks         2       183   │
│                              │                              │
├──────────────────────────────┴──────────────────────────────┤
│ Sources │ Pipeline │ Calibration │ Sync │ Gates │ History  │
└─────────────────────────────────────────────────────────────┘
```

## 8. Implementation priorities

| Phase | Complexity | Independent value |
|---|---|---|
| 1. Tracking and counting | Low–Medium | High |
| 2. Multi-source engine | Medium | High |
| 3. Spatial calibration | Medium | High |
| 4. Temporal synchronization | Medium–High | High |
| 5. Object fusion | High | High |
| 6. Advanced analytics | High | Incremental |

Use recorded video pairs and replayable observation fixtures throughout development. Test synchronization against deliberately injected delays, calibration against held-out landmarks, and counting against manually annotated traffic cycles.

**Keep YOLOv4-tiny initially.** Treat detection as a replaceable component rather than coupling the architecture to a particular model. Its limitations with small, overlapping pedestrians can be addressed independently once the tracking, synchronization and fusion infrastructure is established.

The principal design goal is to evolve `cljn-cv-lab` from a **video-frame processing pipeline into a temporal, spatial scene model**, with video feeds acting as independent observation sources.

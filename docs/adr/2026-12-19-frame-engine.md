# ADR: `cvlab.engine`, the toolkit-free frame loop

- Date: 2026-12-19
- Status: Implemented
- Parent: [gui-shells-and-shared-core](2026-12-19-gui-shells-and-shared-core.md)
- Depends on: [toolkit-free-native-layer](2026-12-19-toolkit-free-native-layer.md)

## Amendment — multiple contexts and opt-in live capture

`engine/make` returns independent state, current frame, pipeline, notification
and FPS atoms. Existing lab arities use `default-context`; its `process` remains
REPL-redefinable. Explicit contexts accept a `[frame stamp]` processor or a
`:make-process` factory, called with the new generation, that resets local
state on each start. Each stamp has
`:generation`, `:frame-id` and `:acquired-ms`, the monotonic clock read when the
frame is grabbed and before it waits for inference. `:timestamps?` adds
`:source-ms`, the media position, or nil when the backend reports none.

With `:live? true` the source owner continuously replaces one raw-frame slot;
a consumer takes that handle before processing. Both raw and display slots
release displaced handles. The owner closes the source and waits for the
consumer before retiring. The UI remains the sole owner of `current`.
Files, patterns and existing lab sources keep the single-worker path.

A context with `:retry {:base-ms :max-ms}` restarts a failed worker as a new
generation after exponential backoff (default 1 s doubling to 60 s), reset
once a worker has delivered a frame. A new `start!` or `cancel!` drops the
pending retry; `stop!` re-cancels while waiting so a racing retry can't
survive. Each retry reopens the source, so YouTube URLs are re-resolved.

## Context

`cvlab.main` mixes the frame loop with Qt. The loop parts are
`produce-frames`, the latest-result slot, `current`, fps, the error and
status state, snapshot, and stop and cancel. The Qt parts are
`cljn-qt.task/worker`, which provides the future, `:on-event` delivery on the
GUI thread and `:on-error`, plus `qt/later!`, `qt/gui`, `canvas/update!` and
`show-status!`.

The worker already drops frames through the slot. It publishes the newest
result there and releases anything older. The `emit!` tokens only wake the
GUI thread. So `task/worker`'s buffering isn't needed: a plain `future`, a
cancel flag and a wake-up hook do the job.

## Decision

### Threads and ownership

- **Worker thread** (one `future` per source): owns the source id. It grabs,
  runs `process`, publishes to `slot`, and calls the notify hook. It never
  touches `current`.
- **UI thread**: the Qt GUI thread, or the GLFW main thread. It owns
  `current`, the result on screen. Only it calls `take-latest!`,
  `drop-current!`, and only it reads `current` for drawing. `snapshot!`
  can run on any thread: it retains an independent handle before saving.
- `state` is an atom that both threads `swap!`.

### Public API

```clojure
(ns cvlab.engine
  (:require [cvlab.pipeline :as p] [cvlab.vision :as cv]))

(def frame-ms 33)
(def default-source {:kind :pattern :width 640 :height 480})

(defonce state      ; same keys as today's cvlab.main/state, plus :generation
  (atom {:worker nil :spec nil :frames 0 :fps 0.0 :proc-ms 0.0
         :error nil :last-snapshot nil :generation 0}))
(defonce current (atom nil))   ; {:frame Mat :shapes [...]}, UI thread only

(defn process "Redefinable from the REPL; default (p/run img @p/pipeline)." [img])

(defn set-notify!
  "Install (f): called from any thread when the UI should call take-latest!
   (new frame, error, worker ended). Coalesced: f is not called again until
   take-latest! has run. Shells install it once at startup."
  [f])

(defn start!   "Cancel the current worker (not waiting) and start one for spec. Returns spec." [spec])
(defn cancel!  "Cancel without waiting. Any thread." [])
(defn stop!    "Cancel and wait up to timeout-ms (default 3000) for the source to close." ([]) ([timeout-ms]))

(defn take-latest!
  "UI thread. Move the newest published result into `current` (releasing
   the previous one), count fps, and handle a worker that ended with an
   error (drops `current`). Returns true when `current` or the status
   changed."
  [])

(defn drop-current! "UI thread. Release and clear `current`." [])
(defn snapshot!     "Save (:frame @current) as PNG in dir (default \"snapshots\"); path or nil." ([]) ([dir]))
(defn shutdown!     "stop! then drop-current!. Call after the UI loop has ended." [])
```

### Behaviour to preserve (moved from `cvlab.main`, same semantics)

- `normalise`: `process` may return a handle, or `{:frame :shapes}`.
- A grab failure is reported in `:error` and retried after 100 ms. The last
  frame stays on screen.
- A `process` failure gets the prefix `"process: "` in `:error`. The input
  frame is released, then retried after 100 ms.
- A successful frame clears `:error`.
- `:proc-ms` is an EMA (0.9/0.1) of grab plus process time.
- Paced sources (pattern, file) sleep for `frame-ms - spent`. A camera isn't
  paced.
- On cancel or failure, the worker releases its slot result, closes its
  source, and sets its `closed` atom.
- fps is measured on the UI thread over windows of at least 0.5 s.
- `:last-snapshot` is set by `snapshot!`. A missing frame records the error
  `"no frame to save yet"`.

### Notify coalescing (new, replaces `task/worker` back-pressure)

```clojure
(defonce ^:private notify-fn (atom (fn [])))
(defonce ^:private notify-pending (atom false))

(defn- notify! []
  (when (compare-and-set! notify-pending false true) (@notify-fn)))

;; take-latest! starts with (reset! notify-pending false)
```

Qt's hook schedules one `qt/later!` per batch. ImGui's hook calls
`glfwPostEmptyEvent` at most once per UI frame.

### Worker failure (replaces `task/worker :on-error`)

The future body is wrapped in a try that covers `cv/open!` and anything that
escapes the per-frame handlers. On failure it:

1. sets `:error` (the ex-message or pr-str),
2. sets `:worker nil` only if the failed worker is still the current one,
   which it checks by comparing `:generation`,
3. sets an internal `drop-pending` flag,
4. calls `notify!`.

`take-latest!` sees `drop-pending` and calls `drop-current!`. That keeps the
release of `current` on the UI thread, as today.

`start!` increments `:generation`. Each worker captures its generation, so a
late failure from a cancelled worker never clobbers the new worker's state.

### Catch clauses

Use `(catch cpp/jank.runtime.object_ref e …)` as the current code does. Add
`(catch cpp/std.exception e …)` around `cv/open!` only if `cvlab.vision/native`
turns out not to cover it (it should). `catch :default` binds nil; see
cljn-qt `docs/clojurenative-gotchas.md`.

### Timing helpers

`cv/now-seconds`, `cv/sleep-ms` and `cv/snapshot-path` come from libcvlab
(native ADR), so the engine has no C++ interop and no `cpp/raw`.

## Consequences

- The Qt shell no longer uses `cljn-qt.task`. The window test's check
  `(= :running (task/status …))` becomes `(some? (:worker @engine/state))`
  plus "frames keep increasing".
- REPL: `(intern 'cvlab.engine 'process …)` or `(defn process …)` in
  `cvlab.engine` works in both shells. The README and
  `examples/repl_demo.jank` change from `cvlab.main` to `cvlab.engine` for
  `process`, `start!`, `snapshot!` and `state`.
- Shells add `set-source!` (UI event → `engine/start!`) and keep any widget
  refresh to themselves.

## Validation

New core test `test/cvlab/engine_test.jank` (flavour `core`, no UI). It
drives the engine with a test notify hook that `deliver`s to an atom, and
polls `take-latest!` from the test thread, which acts as the UI thread:

- pattern source: frames arrive, `:frames` increases, `:fps` > 0 after 1 s;
- `process` redefined to `cv/gray`: the current frame has 1 channel;
- `process` throws: `:error` starts with `"process: "`, then clears after the
  fix;
- `{:kind :camera :index 99}`: `:error` set, `:worker` nil, `current` nil;
- start A, then start B immediately: there's only one open source after
  `stop!` (`cv/open-count`);
- `snapshot!` writes a PNG that reloads with `cv/size` 640×480 (load through
  a new `cv/load` if needed: `cv::imread` in libcvlab);
- notify is coalesced: 50 frames without `take-latest!` call the hook once;
- leaks: `cv/live-count` returns to baseline after `shutdown!` and
  `cv/collect!`.

Success line: `engine frames, errors, sources, snapshot and leaks passed`.

## Implementation notes

Worker identity acts as the cancellation token. Replacing it prevents old
workers from updating status. `:active` counts retiring workers too, so
`stop!` waits for all their sources to close (zero open after shutdown).
The core test checks coalescing over ten produced frames, uses a missing
file for deterministic open failure, and checks handles before GC. PNG
reload and dimensions are covered by the Qt window test.

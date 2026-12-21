# `(qt/get id :parent)` never returns

Found writing the two-window test in `test/cvlab/qt/traffic_test.jank` (2026-12-21).

```clojure
;; w: a top-level QWidget made with (qt/make :QWidget {...}) and shown
(qt/get w :parent)   ; called from a qt/later! step on the GUI thread
```

Observed: the call did not return. The offscreen test binary ran until a 60 s
alarm killed it (exit 142), with no error output. Progress prints placed
before and after the call showed it was this call: "before" printed, "after"
never did. Replacing it with `(:parent (qt/info w))` returned `nil` for the
top-level window at once.

Not established: whether `:parent` is rejected as an unknown property in a way
that blocks instead of throwing, or whether the read deadlocks on the GUI
thread. `qt/get` of other properties (`:enabled`, `:size`, `:text`,
`:window-title`) worked from the same steps. I didn't try it from another
thread, or on a child widget, or in JIT mode.

Expected: a clear `ex-info` for an unknown property, as `qt/set!` gives, or
the parent id.

Workaround here: `qt/info`, which has `:parent`.

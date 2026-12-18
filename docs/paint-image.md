# `:image` and `:text` for cljn-qt.paint

`cvlab.canvas` is a copy of `cljn-qt.paint` with two more commands. It exists
because step 5 needs to draw a frame and overlays in one paint pass, and
`cljn-qt.paint` has only `:background` and `:polyline` (its docs list text and
images as future work).

| command | meaning |
|---|---|
| `[:image mat {:fit :contain}]` | draw a `cv::Mat` handle scaled into the widget, aspect kept and centred (`:stretch` fills) |
| `[:text color size [x y] "s"]` | text with its baseline at `[x y]`, size in pixels |

Same rules as paint: commands are data, all are validated before the first
one draws (a bad one paints the background only, and the error goes to
`qt/on-error`), the handler never sees a `QPainter`.

`canvas/fit` returns the rectangle the image lands in, so overlays computed
in image pixels map to widget pixels as `x*scale + :x`, `y*scale + :y`.

## What a cljn-qt patch would be

Everything is built on cljn-qt's public pieces (`defwidget`,
`jqt_widget::painter()`, `jqt_paint::color`/`polyline`), so nothing in cljn-qt
was changed. To upstream it:

- `:text` is independent of OpenCV and can go into `paint.jank`/`paint.hpp`
  as is (`QPainter::drawText`).
- `:image` needs an image source. cljn-qt has `QImage` resource handles, so
  the generic version takes one of those (`p.drawImage(rect, *image)`). The
  `cv::Mat` version here wraps the Mat's buffer in a `QImage` with no copy
  (`cvlab::mat_view`), which is what makes the 30 fps path cheap; a cljn-qt
  version could accept any handle type that converts to `QImage const &`.
- The validation checks `released?` first, so a frame a worker dropped
  between the handler and the paint is reported as an error instead of
  reading freed memory.

Not done: sending this to cljn-qt. That repo is separate and this is a
design choice for its owner; the copy here works either way.

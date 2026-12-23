# Shibuya traffic demo

`traffic.main` watches Shibuya crossing through two public livestreams: **FNN**
from above and **ANN** from street level. It is a separate Qt executable from
the lab. It is an experiment: see [what works](#status) before trusting a number.

```sh
bb run traffic.main              # two synthetic sources, no network
bb models                        # fetch YOLOv4-tiny
bb run traffic.main traffic.edn  # the two YouTube feeds; needs yt-dlp
bb traffic:day                   # a recording of both feeds, analysis on
```

## Pages

Choose them in the *View* menu.

**Live** shows both feeds, with the controls on the right. Analysis steps start
switched off (`bb traffic:day` starts with them on), so you can add them one at
a time and see what each costs.

![Live page](img/traffic-live.jpg)

**Scene** edits each camera's gate, zone and masks with the mouse.

![Scene page](img/traffic-scene.jpg)

**Pairs** is for clicking the same landmark in both pictures. Four or more pairs
let fusion map ANN onto FNN; the page reports the error of each held-out pair.

![Pairs page](img/traffic-pairs.jpg)

Scene and Pairs save to `<config>.scene.edn`, next to the config. For
`bb traffic:day` that is `target/traffic-day.scene.edn`: it is shared by all
recordings, and `bb clean` deletes it.

Without a config, the same window runs on two test patterns:

![Synthetic sources](img/traffic-synthetic.jpg)

## In a browser

`traffic.web` is the Live page without Qt, so it also runs on a machine with no
display:

```sh
bb run traffic.web target/traffic-day.edn   # then open http://127.0.0.1:8080
```

Every open tab shows the same session: a change in one appears in the others.
The Scene, Pairs and Label pages are Qt only so far, but a saved scene is used.

| Option | Default | |
|---|---|---|
| `--host` | `127.0.0.1` | `0.0.0.0` lets other machines connect. There is **no login or encryption**, so only do this on a network you trust. |
| `--port` | 8080 | The page and its controls |
| `--video-port` | port + 1 | The video. Other machines must be able to reach it too. |

Video takes about [68 Mbit/s per tab](measurements/2026-12-24-web-mjpeg.md);
hidden tabs stop theirs. The page loads Datastar from a CDN, so the browser
needs internet access.

## Analysis per frame

```text
source → playout buffer → detect → (view check) → track + count → history → overlay
                                                                     │
                                         FNN history + ANN history → fusion
```

- **Detect** runs YOLOv4-tiny, or [YOLO11s through Core ML](lab.md#core-ml-detector-macos-optional).
- **View check** compares the view with a `:reference` image, to notice a moved camera.
- **Track + count** gives objects local ids, counts them in the zone and at the gate.
- **History** keeps 90 s of positions, no images.
- **Fusion** checks the time offset between the feeds and, once calibrated,
  matches buses and trucks across them.

## Status

- Local tracks and counts work. They are not verified totals; a track can split
  or change class, and one vehicle can count twice.
- The FNN gate spans the far-left crosswalk; positive means entering the
  intersection. [Night replay results](measurements/fnn-night-cycle.md) show what
  is missed. ANN's zone is provisional.
- The offset check works without calibration. Matching vehicles across the
  cameras waits for reference images and landmark pairs, which `traffic.edn`
  doesn't have yet.
- The 20 s ANN offset is a rough guess that traffic has not confirmed.
- The [dual-camera plan](dual-camera-plan.md) has the calibration, alignment and
  validation requirements.

## Recording

To record both feeds at once for measurement (needs yt-dlp and ffmpeg), run
`bb record traffic.edn 360`. It writes `fnn.ts` and `ann.ts`, plus `.edn`
files with wall-clock start and stop, resolution and media start, under
`target/recordings/<timestamp>/`. Recordings stay local. Check both scenes
before annotating: ANN sometimes loops a standby montage including old
Shibuya footage. Reject clips showing `次のライブ配信までお待ちください`
(“Please wait for the next live broadcast”). To review a six-minute clip:

```sh
ffmpeg -i ann.ts -vf 'fps=1/20,scale=320:-1,tile=4x5' -frames:v 1 ann-review.jpg
```

## Working on a recording

For development without the live feeds, `bb traffic:day` opens the window on
the longest recording started between 07:00 and 16:30 Tokyo time, with
detection, tracking, history, overlay and fusion on. `bb traffic:day <dir>`
uses any other recording. It generates `target/traffic-day.edn` from
`traffic.edn` on every run, with the Core ML detector if its package is in the
models directory. In any config, `:analysis #{:detect :track ...}` sets the
steps on at start. Both files play on one clock and loop together
(`:paced? true :loop-ms n` in a `:file` source); a slow detector drops frames.

## ANN offset

One signed number lines the feeds up: positive when ANN
arrives later than FNN, negative when earlier, 0 for none. The slider and box
on the Live page and the box on the Pairs page set the same value (up to 30 s
either way). Fusion shifts ANN's timestamps by it, and *Align pictures* holds
the earlier feed back in its playout buffer, live or recorded. A longer hold
freezes that picture until the buffer has filled, and costs about 42 MB per
second at 720p. The graph under the slider shows how well each offset fits the
traffic. With *Estimate from traffic*, the pictures follow fusion's lock.

## Replay

To replay a recording through one camera's detector, masks and tracker, run
`bb run replay.main traffic.edn fnn target/recordings/<timestamp>/fnn.ts out.edn 3`.
It processes every third frame and stamps each one with media time, not CPU
speed. It writes one EDN observation per line and prints the counts.
`bb run replay.main traffic.edn fnn out.edn` recomputes the counts from that
file without video or a detector. `test/fixtures/fnn-night-60.edn` is a small committed example.

## Labelling

`bb run label.main <recording.ts>`, or *Label recording…* in the traffic window,
opens a recording for hand labels: scrub with the slider, mark gate crossings and
box crowds. Labels are saved beside the recording as `<recording>.labels.edn`.

![Label window](img/label.jpg)

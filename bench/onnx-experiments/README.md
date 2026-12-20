Throwaway Python experiments behind `docs/measurements/2026-12-20-onnx-detectors.md`.
Not part of the build. They assume a venv with `ultralytics` and `onnx`, the
YOLOX ONNX files in this directory, and `target/recordings/fixture-1/fnn.ts`.
`cycle.py kind model size` writes replay-format EDN into `target/replays/`;
`score.sh` runs the repository's tracker/gate over it; `match.py [agn]` scores
against the hand labels (`agn` ignores vehicle class).

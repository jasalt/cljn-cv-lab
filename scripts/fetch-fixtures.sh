#!/usr/bin/env bash
# Test photos are not committed: fetch OpenCV's lena.jpg sample (a frontal face) (Apache-2.0
# repository) into target/fixtures. Offline is fine: the tests that need it
# say they were skipped.
set -u
cd "$(dirname "$0")/.."
mkdir -p target/fixtures
f=target/fixtures/lena.jpg
[ -s "$f" ] && exit 0
curl -sSL --max-time 30 -o "$f.part" https://raw.githubusercontent.com/opencv/opencv/4.x/samples/data/lena.jpg \
  && file -b "$f.part" | grep -q JPEG && mv -f "$f.part" "$f" || { rm -f "$f.part"; echo "fetch-fixtures: offline, skipping" >&2; }
exit 0

# Sourced by dev, build.sh, run-tests. Sets JANK, jank_flags and module_path,
# and (re)builds target/libcvlab.so.
# Run inside `devenv shell` (see devenv.nix): ClojureNative, Qt and OpenCV then
# share one glibc and the JIT loads them directly.
if [[ -z ${JQT_NIX_ENV:-} ]]; then
  echo "cljn-cv-lab: run inside 'devenv shell' (or 'devenv shell -- ./dev ...')" >&2
  exit 1
fi
JANK=${JANK:-jank}
root=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
qt_src=${CLJN_QT_SRC:-$root/../cljn-qt/src}
[[ -f $qt_src/cljn_qt/core.jank ]] || { echo "cljn-cv-lab: cljn-qt not found at $qt_src (set CLJN_QT_SRC)" >&2; exit 1; }

# OpenCV modules the library uses. The JIT never parses OpenCV headers: only
# native/cvlab/cvlab.hpp (Qt types) is included from ClojureNative.
cv_libs=(-lopencv_core -lopencv_imgproc -lopencv_videoio)

# target/libcvlab.so: all OpenCV code. Rebuilt when native/ changes.
lib=$root/target/libcvlab.so
if [[ ! -f $lib || -n $(find "$root/native" -newer "$lib" \( -name '*.cpp' -o -name '*.hpp' \) | head -1) ]]; then
  mkdir -p "$root/target"
  echo "building $lib" >&2
  ${CXX:-clang++} -std=c++20 -O2 -fPIC -shared -Wall -D QT_NO_KEYWORDS -I "$root/native" \
    "$root"/native/cvlab/*.cpp \
    $(pkg-config --cflags Qt6Gui opencv4) \
    $(pkg-config --libs-only-L opencv4) "${cv_libs[@]}" $(pkg-config --libs Qt6Gui) \
    -o "$lib"
fi

# Keep Qt macros out of native identifiers and generated closure members.
jank_flags=(-D QT_NO_KEYWORDS)
for f in $(pkg-config --cflags --libs Qt6Widgets); do
  case $f in
    -I*|-D*|-L*) jank_flags+=("${f:0:2}" "${f:2}") ;;
    -l*) jank_flags+=("$f") ;;
  esac
done
jank_flags+=(-L "$root/target" -lcvlab -I "$root/src" -I "$root/native" -I "$qt_src")
module_path=src:test:$qt_src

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

# OpenCV modules the library uses. ClojureNative's JIT parses only
# opencv2/core.hpp (through native/cvlab/cvlab.hpp), never imgproc/videoio.
cv_libs=(-lopencv_core -lopencv_imgproc -lopencv_videoio -lopencv_objdetect)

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
# opencv4 cflags: the JIT parses opencv2/core.hpp (for cv::Mat) via cvlab.hpp.
for f in $(pkg-config --cflags --libs Qt6Widgets) $(pkg-config --cflags-only-I opencv4); do
  case $f in
    -I*|-D*|-L*) jank_flags+=("${f:0:2}" "${f:2}") ;;
    -l*) jank_flags+=("$f") ;;
  esac
done
# vision.o uses cv::Mat directly (copy constructor, destructor), so the AOT
# link needs opencv_core itself, not just through libcvlab.so.
for f in $(pkg-config --libs-only-L opencv4); do jank_flags+=("${f:0:2}" "${f:2}"); done
jank_flags+=(-lopencv_core -L "$root/target" -lcvlab -I "$root/src" -I "$root/native" -I "$qt_src")
module_path=src:test:bench:$qt_src

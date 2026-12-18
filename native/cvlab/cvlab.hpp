#pragma once
// Interface to target/libcvlab.so (native/cvlab/cvlab.cpp).
//
// Only opencv2/core.hpp is included (for cv::Mat); imgproc, videoio and the
// rest stay inside the library, so ClojureNative's JIT parses little OpenCV.
// Two frame representations:
//   cv::Mat  the pipeline's currency. mat_handle.hpp makes it a cljn-qt style
//            resource handle (reference counted, so copies are cheap).
//   QImage   the step 1-3 API (gray/blur/canny below), kept as the benchmark
//            baseline and for code that only needs Qt types.
// Sources are integer ids owned by a C++ registry. Errors are
// std::runtime_error or cv::Exception (both std::exception).

#include <opencv2/core.hpp>
#include <QImage>
#include <QString>

namespace cvlab
{
  // ---- sources ---------------------------------------------------------------
  // Each returns a new source id; throws if the source can't be opened.
  long long open_pattern(int width, int height);
  long long open_camera(int index);
  long long open_file(QString const &path); // loops at end of file
  // Frees the source. Unknown ids are ignored.
  void close(long long id);
  // Number of open sources (leak checks in tests).
  int open_count();
  // The next frame (8-bit, BGR or gray), copied into a QImage.
  // Throws if the id is unknown or the source has no frame.
  QImage grab(long long id);

  // ---- ops: QImage in, QImage out (each copies through cv::Mat) ----------------
  QImage gray(QImage const &img);
  QImage blur(QImage const &img, int k); // Gaussian, kernel forced odd
  QImage canny(QImage const &img, double lo, double hi);
  QImage threshold(QImage const &img, double t); // binary, per channel

  // ---- cv::Mat API: no conversion between steps -----------------------------------
  // The next frame as a new Mat (8-bit, BGR or gray). Same errors as grab().
  cv::Mat grab_mat(long long id);
  // Ops never modify their input; each returns a new Mat.
  cv::Mat mat_gray(cv::Mat const &m);
  cv::Mat mat_blur(cv::Mat const &m, int k);
  cv::Mat mat_canny(cv::Mat const &m, double lo, double hi);
  cv::Mat mat_threshold(cv::Mat const &m, double t);
  int mat_width(cv::Mat const &m);
  int mat_height(cv::Mat const &m);
  int mat_channels(cv::Mat const &m);
  // Display and I/O boundary. mat_view shares m's buffer where Qt allows it
  // (3- and 1-channel 8-bit with 4-byte aligned rows), else copies: keep m
  // alive while using the result and don't modify it.
  QImage mat_view(cv::Mat const &m);
  QImage mat_to_image(cv::Mat const &m); // always a copy
  cv::Mat image_to_mat(QImage const &img);
  bool mat_save(cv::Mat const &m, QString const &path); // format from the extension
  QString mat_pixel(cv::Mat const &m, int x, int y);    // "#rrggbb"

  // ---- detection -----------------------------------------------------------------
  // Directory with OpenCV's Haar cascades ($CVLAB_CASCADES, set by devenv), or "".
  QString cascade_dir();
  // Haar cascade face detection. Returns an N x 4 CV_32S Mat of [x y w h] in m's
  // pixel coordinates. The cascade is loaded once per path and cached; detection
  // runs on a copy shrunk to at most 320 px wide. Throws if the cascade can't load.
  cv::Mat detect_faces(cv::Mat const &m, QString const &cascade_path, int min_neighbors);
  int mat_int(cv::Mat const &m, int row, int col); // CV_32S element
  int mat_rows(cv::Mat const &m);
  // A solid 8-bit BGR frame, for tests and placeholders.
  cv::Mat mat_solid(int width, int height, int r, int g, int b);

  // ---- misc -------------------------------------------------------------------
  QString version(); // CV_VERSION
  // Writes an MJPEG .avi of animated test-pattern frames (OpenCV's built-in
  // writer, no ffmpeg needed). Returns false if the writer couldn't open.
  bool write_test_video(QString const &path, int width, int height, int frames, double fps);
}

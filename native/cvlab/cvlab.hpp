#pragma once
// Thin interface to target/libcvlab.so (native/cvlab/cvlab.cpp).
//
// OpenCV stays inside the library: this header includes no OpenCV headers,
// so ClojureNative's JIT parses only Qt value types. Frames cross as QImage,
// which cljn-qt's resource.hpp converts to and from handles. Sources are
// integer ids owned by a C++ registry. Errors are std::runtime_error or
// cv::Exception (both std::exception).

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

  // ---- misc -------------------------------------------------------------------
  QString version(); // CV_VERSION
  // Writes an MJPEG .avi of animated test-pattern frames (OpenCV's built-in
  // writer, no ffmpeg needed). Returns false if the writer couldn't open.
  bool write_test_video(QString const &path, int width, int height, int frames, double fps);
}

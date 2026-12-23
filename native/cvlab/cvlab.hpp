#pragma once
// Interface to target/libcvlab.so (native/cvlab/cvlab.cpp).
//
// Only opencv2/core.hpp is included (for cv::Mat); imgproc, videoio and the
// rest stay inside the library, so ClojureNative's JIT parses little OpenCV.
// Sources are integer ids owned by a C++ registry. Errors are
// std::runtime_error or cv::Exception (both std::exception).

#include <opencv2/core.hpp>
#include <string>
#include <vector>

namespace cvlab
{
  // ---- sources ---------------------------------------------------------------
  // Each returns a new source id; throws if the source can't be opened.
  long long open_pattern(int width, int height);
  long long open_camera(int index);
  // Camera display names in index order; empty where cameras can't be
  // enumerated (Linux for now), so callers fall back to "Camera 0".
  std::vector<std::string> camera_names();
  long long open_file(std::string const &path, long loop); // loop != 0: restart at end of file
  // YouTube (or any yt-dlp supported) page URL. Runs the system yt-dlp, or
  // $CVLAB_YT_DLP, to resolve the media URL, then opens it with FFmpeg.
  long long open_url(std::string const &url);
  // Frees the source. Unknown ids are ignored.
  void close(long long id);
  // Number of open sources (leak checks in tests).
  int open_count();
  // Next frame as a new Mat (8-bit, BGR or gray).
  cv::Mat grab_mat(long long id);
  double position_ms(long long id); // owner only, after grab; negative if unavailable
  // Random access on files; frame_count, source_fps and next_frame are -1 for
  // live sources. seek_frame throws for them, and outside 0..count-1. The
  // next grab returns frame n.
  bool file_exists(std::string const &path);
  // Atomic replace on one filesystem; throws on failure.
  void rename_file(std::string const &from, std::string const &to);
  long long frame_count(long long id);
  double source_fps(long long id);
  long long next_frame(long long id);
  void seek_frame(long long id, long long n);
  std::vector<double> homography(std::vector<double> const &pairs, long ransac);
  double reference_drift(cv::Mat const &frame, std::string const &path);
  // Ops never modify their input; each returns a new Mat.
  cv::Mat mat_gray(cv::Mat const &m);
  cv::Mat mat_blur(cv::Mat const &m, int k);
  cv::Mat mat_canny(cv::Mat const &m, double lo, double hi);
  cv::Mat mat_threshold(cv::Mat const &m, double t);
  // BGR <-> planar YUV 4:2:0 (I420), half the bytes. to_i420 needs a 3-channel
  // frame with even width and height; from_i420 takes what it returned.
  cv::Mat mat_to_i420(cv::Mat const &m);
  cv::Mat mat_from_i420(cv::Mat const &m);
  long long mat_bytes(cv::Mat const &m);
  int mat_width(cv::Mat const &m);
  int mat_height(cv::Mat const &m);
  int mat_channels(cv::Mat const &m);
  bool mat_save(cv::Mat const &m, std::string const &path); // format from the extension
  std::string mat_jpeg(cv::Mat const &m, int quality); // JPEG file bytes; quality 1-100
  cv::Mat mat_load(std::string const &path); // BGR; throws when unreadable
  std::string mat_pixel(cv::Mat const &m, int x, int y);    // "#rrggbb"

  // ---- detection -----------------------------------------------------------------
  // Directory with OpenCV's Haar cascades: $CVLAB_CASCADES, else the one found at
  // build time (CVLAB_DEFAULT_CASCADES), or "".
  std::string cascade_dir();
  // Haar cascade face detection. Returns an N x 4 CV_32S Mat of [x y w h] in m's
  // pixel coordinates. The cascade is loaded once per path and cached; detection
  // runs on a copy shrunk to at most 320 px wide. Throws if the cascade can't load.
  cv::Mat detect_faces(cv::Mat const &m, std::string const &cascade_path, int min_neighbors);
  // Directory with the YOLOv4-tiny model (yolov4-tiny.cfg/.weights, COCO
  // classes): $CVLAB_MODELS, else target/models (fetched by bb models).
  std::string model_dir();
  // COCO object detection with cv::dnn. The network input is about
  // input_width px wide (320-1920, multiple of 32) with the frame's aspect;
  // larger finds smaller objects, slower. Returns an N x 6 CV_32S Mat of
  // [class-id confidence*1000 x y w h] in m's pixel coordinates, all classes.
  // The model is loaded once per directory. Throws if it is missing.
  // model "" is that Darknet YOLOv4-tiny. Otherwise it is a Core ML YOLOv8/11
  // package (macOS only), "<file>[@units]" relative to dir or absolute, units
  // all|gpu|ne|cpu (default all). The package fixes its own square input size,
  // so input_width is ignored; boxes and class ids come back in the same format.
  // Each distinct (dir, model) is loaded once, with its own lock, so models
  // on different engines (gpu, ne) run in parallel.
  cv::Mat detect_objects(cv::Mat const &m, std::string const &dir, int input_width, double min_confidence, std::string const &model);
  int mat_int(cv::Mat const &m, int row, int col); // CV_32S element
  int mat_rows(cv::Mat const &m);
  // A solid 8-bit BGR frame, for tests and placeholders.
  cv::Mat mat_solid(int width, int height, int r, int g, int b);

  // ---- misc -------------------------------------------------------------------
  double now_seconds();
  void sleep_ms(int ms);
  std::string snapshot_path(std::string const &dir);
  std::string version(); // CV_VERSION
  // Writes an MJPEG .avi of animated test-pattern frames (OpenCV's built-in
  // writer, no ffmpeg needed). Returns false if the writer couldn't open.
  bool write_test_video(std::string const &path, int width, int height, int frames, double fps);
}

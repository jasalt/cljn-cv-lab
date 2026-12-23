// target/libcvlab.so: all OpenCV use lives here (see cvlab.hpp).
#include "cvlab/cvlab.hpp"

#include <opencv2/core.hpp>
#include <opencv2/imgproc.hpp>
#include <opencv2/objdetect.hpp>
#include <opencv2/dnn.hpp>
#include <opencv2/calib3d.hpp>
#include <opencv2/features2d.hpp>
#include <opencv2/videoio.hpp>
#include <opencv2/core/utils/logger.hpp>

#include <opencv2/imgcodecs.hpp>
#include <chrono>
#include <cstdio>
#include <ctime>
#include <filesystem>
#include <thread>
#include <cmath>
#include <cstdint>
#include <cstdlib>
#include <memory>
#include <mutex>
#include <stdexcept>
#include <algorithm>
#include <string>
#include <unordered_map>
#include <vector>

#include <cctype>
#include <cerrno>
#include <cstring>
#include <fcntl.h>
#include <poll.h>
#include <signal.h>
#include <spawn.h>
#include <sys/wait.h>
#include <unistd.h>

extern char **environ;

#ifdef __APPLE__
#include <mach-o/dyld.h>
#endif

#ifdef __APPLE__
// mac_camera.mm: built-in cameras first, so camera 0 is the machine's own
// rather than whatever uniqueID sorting puts first.
int cvlab_camera_remap(int index);
std::vector<std::string> cvlab_camera_names();
// mac_coreml.mm: Core ML model loading and raw prediction (see detect_coreml).
void *cvlab_coreml_load(std::string const &path, std::string const &units, int &size);
void cvlab_coreml_free(void *handle);
void cvlab_coreml_predict(void *handle, uint8_t const *bgra, std::vector<float> &out, int &rows, int &cols);
#endif

namespace cvlab
{
  namespace
  {
    // OpenCV logs backend probing (V4L2, GStreamer) as warnings; failures
    // reach callers as exceptions. OPENCV_LOG_LEVEL overrides.
    [[maybe_unused]] bool const quiet{ [] {
      if(!std::getenv("OPENCV_LOG_LEVEL"))
      {
        cv::utils::logging::setLogLevel(cv::utils::logging::LOG_LEVEL_ERROR);
      }
      return true;
    }() };

    struct source
    {
      virtual ~source() = default;
      virtual double position() { return -1; }
      // Random access, for sources with a known length (files). -1 / false otherwise.
      virtual long long frame_count() { return -1; }
      virtual double fps() { return -1; }
      virtual long long next_frame() { return -1; } // index the next read returns
      virtual bool seek(long long) { return false; }
      // False when no frame is available.
      virtual bool read(cv::Mat &out) = 0;
      std::mutex m; // one reader at a time per source
    };

    // Animated synthetic frames: needs no camera, files or codecs.
    cv::Mat pattern_frame(int w, int h, long long n)
    {
      cv::Mat f(h, w, CV_8UC3);
      // Hue gradient drifting to the right.
      cv::Mat hsv(h, w, CV_8UC3);
      for(int y{}; y < h; ++y)
      {
        auto *row{ hsv.ptr<cv::Vec3b>(y) };
        for(int x{}; x < w; ++x)
        {
          row[x] = { static_cast<uchar>((x * 180 / w + n) % 180),
                     static_cast<uchar>(120 + 100 * y / h),
                     200 };
        }
      }
      cv::cvtColor(hsv, f, cv::COLOR_HSV2BGR);
      // Grid lines give Canny something to find.
      for(int x{}; x < w; x += 40)
      {
        cv::line(f, { x, 0 }, { x, h - 1 }, { 40, 40, 40 }, 1);
      }
      for(int y{}; y < h; y += 40)
      {
        cv::line(f, { 0, y }, { w - 1, y }, { 40, 40, 40 }, 1);
      }
      // A bouncing ball.
      double const t{ n / 30.0 };
      cv::Point const c{ static_cast<int>(w / 2 + (w / 3) * std::sin(t * 1.3)),
                         static_cast<int>(h / 2 + (h / 3) * std::sin(t * 2.1)) };
      cv::circle(f, c, std::max(8, h / 10), { 255, 255, 255 }, cv::FILLED, cv::LINE_AA);
      cv::circle(f, c, std::max(8, h / 10), { 0, 0, 0 }, 2, cv::LINE_AA);
      cv::putText(f, "cljn-cv-lab " + std::to_string(n), { 10, h - 12 },
                  cv::FONT_HERSHEY_SIMPLEX, 0.6, { 255, 255, 255 }, 2, cv::LINE_AA);
      return f;
    }

    struct pattern_source : source
    {
      int w, h;
      long long n{};
      pattern_source(int w, int h) : w{ w }, h{ h } {}
      bool read(cv::Mat &out) override
      {
        out = pattern_frame(w, h, n++);
        return true;
      }
    };

    struct capture_source : source
    {
      cv::VideoCapture cap;
      bool loop;
      double position() override { return cap.get(cv::CAP_PROP_POS_MSEC); }
      long long frame_count() override
      {
        double const n{ cap.get(cv::CAP_PROP_FRAME_COUNT) };
        return n > 0 ? static_cast<long long>(n) : -1;
      }
      double fps() override
      {
        double const f{ cap.get(cv::CAP_PROP_FPS) };
        return f > 0 ? f : -1;
      }
      long long next_frame() override { return static_cast<long long>(cap.get(cv::CAP_PROP_POS_FRAMES)); }
      bool seek(long long n) override { return cap.set(cv::CAP_PROP_POS_FRAMES, static_cast<double>(n)); }
      capture_source(cv::VideoCapture c, bool loop) : cap{ std::move(c) }, loop{ loop } {}
      bool read(cv::Mat &out) override
      {
        if(cap.read(out) && !out.empty())
        {
          return true;
        }
        if(!loop)
        {
          return false;
        }
        cap.set(cv::CAP_PROP_POS_FRAMES, 0);
        return cap.read(out) && !out.empty();
      }
    };

    // V4L2 reads fail transiently (select timeout, DQBUF EAGAIN, a dropped USB
    // frame) and a device can wedge until reopened. Retry once, then reopen.
    // V4L2 exists only on Linux; macOS captures through AVFoundation.
    inline cv::VideoCaptureAPIs cvlab_camera_backend()
    {
#ifdef __APPLE__
      return cv::CAP_AVFOUNDATION;
#else
      return cv::CAP_V4L2;
#endif
    }

    struct camera_source : source
    {
      int index;
      cv::VideoCapture cap;
#ifdef __APPLE__
      int device; // remapped AVFoundation index
      camera_source(int index, int device, cv::VideoCapture c)
        : index{ index }, cap{ std::move(c) }, device{ device } {}
      int opencv_index() const { return device; }
#else
      camera_source(int index, cv::VideoCapture c) : index{ index }, cap{ std::move(c) } {}
      int opencv_index() const { return index; }
#endif
      bool read_once(cv::Mat &out) { return cap.isOpened() && cap.read(out) && !out.empty(); }
      bool read(cv::Mat &out) override
      {
        if(read_once(out) || read_once(out))
        {
          return true;
        }
        cap.release();
        cap.open(opencv_index(), cvlab_camera_backend());
        return read_once(out);
      }
    };

    std::mutex registry_m;
    std::unordered_map<long long, std::shared_ptr<source>> sources;
    long long next_id{ 1 };

    long long add(std::shared_ptr<source> s)
    {
      std::lock_guard l{ registry_m };
      sources.emplace(next_id, std::move(s));
      return next_id++;
    }

    std::shared_ptr<source> find(long long id)
    {
      std::lock_guard l{ registry_m };
      auto const it{ sources.find(id) };
      if(it == sources.end())
      {
        throw std::runtime_error{ "cvlab: unknown source " + std::to_string(id) };
      }
      return it->second;
    }

  }

  long long open_pattern(int width, int height)
  {
    if(width < 16 || height < 16)
    {
      throw std::runtime_error{ "cvlab: pattern must be at least 16x16" };
    }
    return add(std::make_shared<pattern_source>(width, height));
  }

  std::vector<std::string> camera_names()
  {
#ifdef __APPLE__
    return cvlab_camera_names();
#else
    return {};
#endif
  }

  long long open_camera(int index)
  {
#ifdef __APPLE__
    int const device{ cvlab_camera_remap(index) };
    if(device < 0)
    {
      throw std::runtime_error{ "cvlab: camera " + std::to_string(index) + " not available" };
    }
    cv::VideoCapture c{ device, cvlab_camera_backend() };
#else
    cv::VideoCapture c{ index, cvlab_camera_backend() };
#endif
    if(!c.isOpened())
    {
      throw std::runtime_error{ "cvlab: camera " + std::to_string(index) + " not available" };
    }
#ifdef __APPLE__
    return add(std::make_shared<camera_source>(index, device, std::move(c)));
#else
    return add(std::make_shared<camera_source>(index, std::move(c)));
#endif
  }

  long long open_file(std::string const &p, long loop)
  {
    cv::VideoCapture c{ p };
    if(!c.isOpened())
    {
      throw std::runtime_error{ "cvlab: can't open video " + p };
    }
    return add(std::make_shared<capture_source>(std::move(c), loop != 0));
  }

  namespace
  {
    // Run yt-dlp (PATH, or $CVLAB_YT_DLP) without a shell, so the URL is never
    // interpreted. stdout and stderr share one pipe: on success the last line
    // is the media URL, on failure it is yt-dlp's error message.
    //
    // Format: frames only, so prefer a video-only stream (bv*), then a muxed
    // one (b). best[...] alone matches only muxed formats, which YouTube may
    // not offer, e.g. yt-dlp without a JS runtime sees only video-only HLS
    // formats for livestreams: "Requested format is not available".
    std::string resolve_url(std::string const &url)
    {
      char const *env{ std::getenv("CVLAB_YT_DLP") };
      std::string const exe{ env && *env ? env : "yt-dlp" };
      std::vector<std::string> args{ exe,         "--no-playlist", "--no-warnings",
                                     "-f",        "bv*[height<=720]/b[height<=720]/bv*/b",
                                     "-g",        "--", url };
      std::vector<char *> argv;
      for(auto &a : args)
      {
        argv.push_back(a.data());
      }
      argv.push_back(nullptr);

      int fd[2];
      // pipe2 is Linux-only; set close-on-exec portably instead.
      if(pipe(fd) != 0)
      {
        throw std::runtime_error{ "cvlab: pipe failed" };
      }
      if(fcntl(fd[0], F_SETFD, FD_CLOEXEC) == -1
         || fcntl(fd[1], F_SETFD, FD_CLOEXEC) == -1)
      {
        ::close(fd[0]);
        ::close(fd[1]);
        throw std::runtime_error{ "cvlab: fcntl failed" };
      }
      posix_spawn_file_actions_t fa;
      posix_spawn_file_actions_init(&fa);
      posix_spawn_file_actions_addopen(&fa, 0, "/dev/null", O_RDONLY, 0);
      posix_spawn_file_actions_adddup2(&fa, fd[1], 1);
      posix_spawn_file_actions_adddup2(&fa, fd[1], 2);
      posix_spawn_file_actions_addclose(&fa, fd[0]);
      pid_t pid{};
      int const rc{ posix_spawnp(&pid, exe.c_str(), &fa, nullptr, argv.data(), environ) };
      posix_spawn_file_actions_destroy(&fa);
      ::close(fd[1]);
      if(rc != 0)
      {
        ::close(fd[0]);
        throw std::runtime_error{ rc == ENOENT
                                    ? "cvlab: " + exe
                                        + " not found on PATH (install yt-dlp, or set CVLAB_YT_DLP)"
                                    : "cvlab: can't run " + exe + ": " + std::strerror(rc) };
      }
      // A hung resolver must not pin the worker: kill it at the deadline.
      char const *limit{ std::getenv("CVLAB_YT_DLP_TIMEOUT_MS") };
      int const timeout_ms{ limit && *limit ? std::max(1, std::atoi(limit)) : 30000 };
      auto const deadline{ std::chrono::steady_clock::now() + std::chrono::milliseconds{ timeout_ms } };
      std::string out;
      char buf[4096];
      bool timed_out{ false };
      for(;;)
      {
        auto const left{ std::chrono::duration_cast<std::chrono::milliseconds>(
                           deadline - std::chrono::steady_clock::now())
                           .count() };
        if(left <= 0)
        {
          timed_out = true;
          break;
        }
        pollfd p{ fd[0], POLLIN, 0 };
        int const ready{ ::poll(&p, 1, static_cast<int>(left)) };
        if(ready < 0 && errno == EINTR)
        {
          continue;
        }
        if(ready <= 0)
        {
          timed_out = ready == 0;
          break;
        }
        ssize_t const n{ ::read(fd[0], buf, sizeof buf) };
        if(n > 0)
        {
          out.append(buf, static_cast<size_t>(n));
        }
        else if(n == 0 || errno != EINTR)
        {
          break;
        }
      }
      ::close(fd[0]);
      if(timed_out)
      {
        ::kill(pid, SIGKILL);
      }
      int status{};
      while(waitpid(pid, &status, 0) < 0 && errno == EINTR)
      {
      }
      if(timed_out)
      {
        throw std::runtime_error{ "cvlab: yt-dlp: timed out after " + std::to_string(timeout_ms) + " ms" };
      }

      while(!out.empty() && std::isspace(static_cast<unsigned char>(out.back())))
      {
        out.pop_back();
      }
      std::string const last{ out.substr(out.find_last_of('\n') + 1) };
      if(!WIFEXITED(status) || WEXITSTATUS(status) != 0 || last.empty())
      {
        throw std::runtime_error{ "cvlab: yt-dlp: " + (last.empty() ? std::string{ "failed" } : last) };
      }
      return last;
    }
  }

  long long open_url(std::string const &url)
  {
    if(url.empty())
    {
      throw std::runtime_error{ "cvlab: no URL" };
    }
    auto const media{ resolve_url(url) };
    cv::VideoCapture c{ media,
                        cv::CAP_FFMPEG,
                        { cv::CAP_PROP_OPEN_TIMEOUT_MSEC, 15000, cv::CAP_PROP_READ_TIMEOUT_MSEC, 10000 } };
    if(!c.isOpened())
    {
      throw std::runtime_error{ "cvlab: can't open stream for " + url };
    }
    // No looping: a stream ends, or fails and the user opens it again.
    return add(std::make_shared<capture_source>(std::move(c), false));
  }

  void close(long long id)
  {
    std::shared_ptr<source> s;
    {
      std::lock_guard l{ registry_m };
      auto const it{ sources.find(id) };
      if(it == sources.end())
      {
        return;
      }
      s = std::move(it->second);
      sources.erase(it);
    }
    // Released outside the registry lock; waits for an in-flight read.
    std::lock_guard l{ s->m };
  }

  int open_count()
  {
    std::lock_guard l{ registry_m };
    return static_cast<int>(sources.size());
  }

  // ---- cv::Mat ops ---------------------------------------------------------------

  cv::Mat grab_mat(long long id)
  {
    auto const s{ find(id) };
    cv::Mat f;
    std::lock_guard l{ s->m };
    if(!s->read(f))
    {
      throw std::runtime_error{ "cvlab: source " + std::to_string(id) + " has no frame" };
    }
    return f;
  }

  double position_ms(long long id)
  {
    auto s = find(id);
    std::lock_guard l{ s->m };
    return s->position();
  }

  bool file_exists(std::string const &path)
  {
    std::error_code ec;
    return std::filesystem::exists(path, ec);
  }

  void rename_file(std::string const &from, std::string const &to)
  {
    std::error_code ec;
    std::filesystem::rename(from, to, ec);
    if(ec)
    {
      throw std::runtime_error{ "cvlab: can't rename " + from + " to " + to + ": " + ec.message() };
    }
  }

  long long frame_count(long long id)
  {
    auto const s{ find(id) };
    std::lock_guard l{ s->m };
    return s->frame_count();
  }

  double source_fps(long long id)
  {
    auto const s{ find(id) };
    std::lock_guard l{ s->m };
    return s->fps();
  }

  long long next_frame(long long id)
  {
    auto const s{ find(id) };
    std::lock_guard l{ s->m };
    return s->next_frame();
  }

  void seek_frame(long long id, long long n)
  {
    auto const s{ find(id) };
    std::lock_guard l{ s->m };
    long long const count{ s->frame_count() };
    if(count < 0)
    {
      throw std::runtime_error{ "cvlab: source " + std::to_string(id) + " can't seek" };
    }
    if(n < 0 || n >= count)
    {
      throw std::runtime_error{ "cvlab: frame " + std::to_string(n) + " is outside 0.." + std::to_string(count - 1) };
    }
    if(!s->seek(n))
    {
      throw std::runtime_error{ "cvlab: seek to frame " + std::to_string(n) + " failed" };
    }
  }

  // ransac: robust fit that ignores outliers (4 px); otherwise least squares
  // over all pairs, so a bad pair shows up in the errors instead of vanishing.
  std::vector<double> homography(std::vector<double> const &pairs, long ransac)
  {
    if(pairs.size() < 16 || pairs.size() % 4) throw std::runtime_error("need four or more point pairs");
    std::vector<cv::Point2d> a, b;
    for(size_t i = 0; i < pairs.size(); i += 4)
    {
      a.emplace_back(pairs[i], pairs[i+1]);
      b.emplace_back(pairs[i+2], pairs[i+3]);
    }
    auto h = ransac ? cv::findHomography(a, b, cv::RANSAC, 4) : cv::findHomography(a, b, 0);
    if(h.empty() || !cv::checkRange(h) || std::abs(cv::determinant(h)) < 1e-12)
      throw std::runtime_error("invalid landmark geometry");
    return {h.begin<double>(), h.end<double>()};
  }

  // Maximum corner displacement in pixels; lack of evidence also disables fusion.
  double reference_drift(cv::Mat const &frame, std::string const &path)
  {
    auto ref = cv::imread(path, cv::IMREAD_GRAYSCALE);
    if(ref.empty() || ref.size() != frame.size()) return -1;
    auto orb = cv::ORB::create(1500);
    std::vector<cv::KeyPoint> a, b;
    cv::Mat da, db;
    orb->detectAndCompute(ref, cv::noArray(), a, da);
    orb->detectAndCompute(frame, cv::noArray(), b, db);
    if(da.empty() || db.empty()) return -1;
    std::vector<cv::DMatch> matches;
    cv::BFMatcher(cv::NORM_HAMMING, true).match(da, db, matches);
    std::vector<cv::Point2f> p, q;
    for(auto const &m : matches) if(m.distance < 45)
    {
      p.push_back(a[m.queryIdx].pt);
      q.push_back(b[m.trainIdx].pt);
    }
    if(p.size() < 20) return -1;
    cv::Mat mask;
    auto h = cv::findHomography(p, q, cv::RANSAC, 3, mask);
    if(h.empty() || cv::countNonZero(mask) < 20) return -1;
    float w = frame.cols, t = frame.rows;
    std::vector<cv::Point2f> corners{{0,0},{w,0},{w,t},{0,t}}, mapped;
    cv::perspectiveTransform(corners, mapped, h);
    return cv::norm(corners, mapped, cv::NORM_INF);
  }

  cv::Mat mat_gray(cv::Mat const &m)
  {
    if(m.channels() == 1)
    {
      return m;
    }
    cv::Mat out;
    cv::cvtColor(m, out, cv::COLOR_BGR2GRAY);
    return out;
  }

  cv::Mat mat_to_i420(cv::Mat const &m)
  {
    if(m.channels() != 3 || m.cols % 2 || m.rows % 2)
    {
      throw std::runtime_error{ "to-i420: needs a 3-channel frame with even width and height" };
    }
    cv::Mat out;
    cv::cvtColor(m, out, cv::COLOR_BGR2YUV_I420);
    return out;
  }

  cv::Mat mat_from_i420(cv::Mat const &m)
  {
    if(m.channels() != 1 || m.rows % 3)
    {
      throw std::runtime_error{ "from-i420: not an I420 frame" };
    }
    cv::Mat out;
    cv::cvtColor(m, out, cv::COLOR_YUV2BGR_I420);
    return out;
  }

  long long mat_bytes(cv::Mat const &m) { return static_cast<long long>(m.total() * m.elemSize()); }

  cv::Mat mat_blur(cv::Mat const &m, int k)
  {
    k = std::max(1, k) | 1;
    cv::Mat out;
    cv::GaussianBlur(m, out, { k, k }, 0);
    return out;
  }

  cv::Mat mat_canny(cv::Mat const &m, double lo, double hi)
  {
    cv::Mat out;
    cv::Canny(m, out, lo, hi);
    return out;
  }

  cv::Mat mat_threshold(cv::Mat const &m, double t)
  {
    cv::Mat out;
    cv::threshold(m, out, t, 255, cv::THRESH_BINARY);
    return out;
  }

  int mat_width(cv::Mat const &m) { return m.cols; }
  int mat_height(cv::Mat const &m) { return m.rows; }
  int mat_channels(cv::Mat const &m) { return m.channels(); }

  bool mat_save(cv::Mat const &m, std::string const &path) { return cv::imwrite(path, m); }

  std::string mat_jpeg(cv::Mat const &m, int quality)
  {
    std::vector<unsigned char> out;
    if(m.empty() || !cv::imencode(".jpg", m, out, { cv::IMWRITE_JPEG_QUALITY, quality }))
    {
      throw std::runtime_error{ "cvlab: can't encode a JPEG" };
    }
    return { out.begin(), out.end() };
  }

  cv::Mat mat_load(std::string const &path)
  {
    auto m{ cv::imread(path, cv::IMREAD_COLOR) };
    if(m.empty())
    {
      throw std::runtime_error{ "cvlab: can't read image " + path };
    }
    return m;
  }

  std::string mat_pixel(cv::Mat const &m, int x, int y)
  {
    if(x < 0 || y < 0 || x >= m.cols || y >= m.rows)
    {
      throw std::runtime_error{ "cvlab: pixel outside the image" };
    }
    if(m.type() != CV_8UC1 && m.type() != CV_8UC3)
      throw std::runtime_error{ "cvlab: unsupported Mat type" };
    auto const *p{ m.ptr(y, x) };
    int const offset{ m.channels() == 3 ? 1 : 0 };
    char hex[8];
    std::snprintf(hex, sizeof hex, "#%02x%02x%02x", p[2 * offset], p[offset], p[0]);
    return hex;
  }


  // ---- detection ---------------------------------------------------------------------

  namespace
  {
    // Directory of the running executable, for resources bundled beside it in
    // a release folder. Empty if unavailable.
    std::filesystem::path executable_dir()
    {
#ifdef __APPLE__
      char buf[8192];
      uint32_t size{ sizeof buf };
      if(_NSGetExecutablePath(buf, &size) != 0)
      {
        return {};
      }
      std::error_code ec;
      auto const p{ std::filesystem::weakly_canonical(buf, ec) };
      return ec ? std::filesystem::path{} : p.parent_path();
#elif defined(__linux__)
      std::error_code ec;
      auto const p{ std::filesystem::read_symlink("/proc/self/exe", ec) };
      return ec ? std::filesystem::path{} : p.parent_path();
#else
      return {};
#endif
    }

    std::filesystem::path resource_dir()
    {
      // Native .app layout: Resources/models and Resources/share. The loose
      // release layout (models/ and share/ beside the exe) remains supported.
      auto const exe{ executable_dir() };
      if(!exe.empty() && exe.parent_path().filename() == "Contents")
      {
        auto const resources{ exe.parent_path() / "Resources" };
        std::error_code ec;
        if(std::filesystem::is_directory(resources, ec)) return resources;
      }
      return exe;
    }

    bool existing_dir(std::filesystem::path const &p)
    {
      std::error_code ec;
      return std::filesystem::is_directory(p, ec);
    }

    struct cascade
    {
      std::mutex m; // CascadeClassifier::detectMultiScale isn't const-safe
      cv::CascadeClassifier c;
    };
    std::mutex cascades_m;
    std::unordered_map<std::string, std::shared_ptr<cascade>> cascades;

    std::shared_ptr<cascade> load_cascade(std::string const &path)
    {
      std::lock_guard l{ cascades_m };
      auto &slot{ cascades[path] };
      if(!slot)
      {
        auto c{ std::make_shared<cascade>() };
        if(!c->c.load(path))
        {
          cascades.erase(path);
          throw std::runtime_error{ "cvlab: can't load cascade " + path };
        }
        slot = std::move(c);
      }
      return slot;
    }
  }

  std::string cascade_dir()
  {
    // $CVLAB_CASCADES overrides a release folder's share/haarcascades, then
    // the directory found when libcvlab was built (OpenCV's install prefix,
    // see bb/cvlab/native.clj).
    auto const *d{ std::getenv("CVLAB_CASCADES") };
    if(d && *d) return std::string{ d };
    auto const local{ resource_dir() / "share" / "haarcascades" };
    if(!local.empty() && existing_dir(local)) return local.string();
#ifdef CVLAB_DEFAULT_CASCADES
    return CVLAB_DEFAULT_CASCADES;
#else
    return std::string{};
#endif
  }

  cv::Mat detect_faces(cv::Mat const &m, std::string const &cascade_path, int min_neighbors)
  {
    if(cascade_path.empty() || (cascade_path.front() == '/' && cascade_path.find('/', 1) == std::string::npos))
      throw std::runtime_error{ "cvlab: no cascade directory (set CVLAB_CASCADES): " + cascade_path };
    auto const c{ load_cascade(cascade_path) };
    cv::Mat small{ mat_gray(m) };
    double const f{ std::min(1.0, 320.0 / small.cols) };
    if(f < 1.0)
    {
      cv::resize(small, small, {}, f, f, cv::INTER_AREA);
    }
    // A grayscale input may share its pixel buffer with small.
    cv::Mat equalized;
    cv::equalizeHist(small, equalized);
    std::vector<cv::Rect> found;
    {
      std::lock_guard l{ c->m };
      c->c.detectMultiScale(equalized, found, 1.1, std::max(1, min_neighbors), 0,
                            { std::max(20, small.cols / 16), std::max(20, small.cols / 16) });
    }
    cv::Mat out(static_cast<int>(found.size()), 4, CV_32S);
    for(int i{}; i < out.rows; ++i)
    {
      auto *row{ out.ptr<int>(i) };
      row[0] = static_cast<int>(std::lround(found[i].x / f));
      row[1] = static_cast<int>(std::lround(found[i].y / f));
      row[2] = static_cast<int>(std::lround(found[i].width / f));
      row[3] = static_cast<int>(std::lround(found[i].height / f));
    }
    return out;
  }

  namespace
  {
    struct detector
    {
      std::mutex m; // a dnn::Net runs one forward pass at a time
      cv::dnn::DetectionModel model;
    };
    std::mutex detectors_m;
    std::unordered_map<std::string, std::shared_ptr<detector>> detectors;

    std::shared_ptr<detector> load_detector(std::string const &dir)
    {
      std::lock_guard l{ detectors_m };
      auto &slot{ detectors[dir] };
      if(!slot)
      {
        auto const cfg{ dir + "/yolov4-tiny.cfg" };
        auto const weights{ dir + "/yolov4-tiny.weights" };
        if(!std::filesystem::exists(cfg) || !std::filesystem::exists(weights))
        {
          detectors.erase(dir);
          throw std::runtime_error{ "cvlab: no YOLOv4-tiny model in " + dir + " (run bb models)" };
        }
        auto d{ std::make_shared<detector>() };
        d->model = cv::dnn::DetectionModel{ cv::dnn::readNetFromDarknet(cfg, weights) };
        d->model.setInputScale(cv::Scalar::all(1.0 / 255));
        d->model.setInputSwapRB(true);
        // A car box must not suppress the person next to it.
        d->model.setNmsAcrossClasses(false);
        slot = std::move(d);
      }
      return slot;
    }
  }

  std::string model_dir()
  {
    auto const *d{ std::getenv("CVLAB_MODELS") };
    if(d && *d) return std::string{ d };
    auto const local{ resource_dir() / "models" };
    if(!local.empty() && existing_dir(local)) return local.string();
    return std::string{ "target/models" };
  }

#ifdef __APPLE__
  namespace
  {
    struct coreml_detector
    {
      std::mutex m; // one prediction at a time per model; separate models run in parallel
      void *handle{};
      int size{};
      ~coreml_detector() { cvlab_coreml_free(handle); }
    };
    std::mutex coreml_m;
    std::unordered_map<std::string, std::shared_ptr<coreml_detector>> coreml_models;

    std::shared_ptr<coreml_detector> load_coreml(std::string const &dir, std::string const &spec)
    {
      std::lock_guard l{ coreml_m };
      auto &slot{ coreml_models[dir + "\n" + spec] };
      if(!slot)
      {
        auto const at{ spec.find('@') };
        auto const file{ spec.substr(0, at) };
        auto const units{ at == std::string::npos ? std::string{ "all" } : spec.substr(at + 1) };
        auto const path{ std::filesystem::path{ file }.is_absolute() ? file : dir + "/" + file };
        auto d{ std::make_shared<coreml_detector>() };
        try
        {
          d->handle = cvlab_coreml_load(path, units, d->size);
        }
        catch(...)
        {
          coreml_models.erase(dir + "\n" + spec);
          throw;
        }
        slot = std::move(d);
      }
      return slot;
    }

    // YOLOv8/YOLO11 export: output [4 + classes, anchors], rows cx cy w h then
    // class scores. The frame is letterboxed (aspect kept, grey 114 padding) into
    // the model's square input; boxes are mapped back to frame pixels.
    cv::Mat detect_coreml(cv::Mat const &m, std::string const &dir, std::string const &spec, double min_confidence)
    {
      auto const d{ load_coreml(dir, spec) };
      cv::Mat bgr;
      if(m.channels() == 1) cv::cvtColor(m, bgr, cv::COLOR_GRAY2BGR);
      else bgr = m;
      int const s{ d->size };
      double const scale{ std::min(static_cast<double>(s) / bgr.cols, static_cast<double>(s) / bgr.rows) };
      int const w{ std::max(1, static_cast<int>(std::lround(bgr.cols * scale))) };
      int const h{ std::max(1, static_cast<int>(std::lround(bgr.rows * scale))) };
      int const px{ (s - w) / 2 };
      int const py{ (s - h) / 2 };
      cv::Mat canvas(s, s, CV_8UC3, cv::Scalar::all(114));
      cv::Mat resized;
      cv::resize(bgr, resized, cv::Size{ w, h }, 0, 0, cv::INTER_LINEAR);
      resized.copyTo(canvas(cv::Rect{ px, py, w, h }));
      cv::Mat bgra;
      cv::cvtColor(canvas, bgra, cv::COLOR_BGR2BGRA);

      std::vector<float> out;
      int rows{};
      int cols{};
      {
        std::lock_guard l{ d->m };
        cvlab_coreml_predict(d->handle, bgra.data, out, rows, cols);
      }
      if(rows < 5) throw std::runtime_error{ "cvlab: Core ML output has no class scores" };
      int const classes{ rows - 4 };
      std::vector<cv::Rect> boxes;
      std::vector<float> scores;
      std::vector<int> ids;
      for(int i{}; i < cols; ++i)
      {
        int best{};
        float conf{ out[static_cast<size_t>(4) * cols + i] };
        for(int c{ 1 }; c < classes; ++c)
        {
          auto const v{ out[static_cast<size_t>(4 + c) * cols + i] };
          if(v > conf) { conf = v; best = c; }
        }
        if(conf < min_confidence) continue;
        float const cx{ out[i] };
        float const cy{ out[static_cast<size_t>(cols) + i] };
        float const bw{ out[static_cast<size_t>(2) * cols + i] };
        float const bh{ out[static_cast<size_t>(3) * cols + i] };
        auto const x0{ (cx - bw / 2 - px) / scale };
        auto const y0{ (cy - bh / 2 - py) / scale };
        boxes.emplace_back(static_cast<int>(std::lround(x0)), static_cast<int>(std::lround(y0)),
                           static_cast<int>(std::lround(bw / scale)), static_cast<int>(std::lround(bh / scale)));
        scores.push_back(conf);
        ids.push_back(best);
      }
      // A car box must not suppress the person next to it: NMS per class.
      std::vector<int> keep;
      cv::dnn::NMSBoxesBatched(boxes, scores, ids, static_cast<float>(min_confidence), 0.45f, keep);
      cv::Mat result(static_cast<int>(keep.size()), 6, CV_32S);
      for(int i{}; i < result.rows; ++i)
      {
        auto const k{ static_cast<size_t>(keep[i]) };
        auto const b{ boxes[k] & cv::Rect{ 0, 0, m.cols, m.rows } };
        auto *row{ result.ptr<int>(i) };
        row[0] = ids[k];
        row[1] = static_cast<int>(std::lround(scores[k] * 1000));
        row[2] = b.x;
        row[3] = b.y;
        row[4] = b.width;
        row[5] = b.height;
      }
      return result;
    }
  }
#endif

  cv::Mat detect_objects(cv::Mat const &m, std::string const &dir, int input_width, double min_confidence, std::string const &model)
  {
    if(!model.empty())
    {
#ifdef __APPLE__
      return detect_coreml(m, dir, model, min_confidence);
#else
      throw std::runtime_error{ "cvlab: Core ML models need macOS (model " + model + ")" };
#endif
    }
    auto const d{ load_detector(dir) };
    // Network input: about input_width wide, frame aspect, both multiples of 32.
    auto const r32{ [](double v) { return std::max(32, static_cast<int>(std::lround(v / 32)) * 32); } };
    int const w{ r32(std::clamp(input_width, 320, 1920)) };
    int const h{ r32(static_cast<double>(w) * m.rows / std::max(1, m.cols)) };
    cv::Mat bgr;
    if(m.channels() == 1)
    {
      cv::cvtColor(m, bgr, cv::COLOR_GRAY2BGR);
    }
    else
    {
      bgr = m;
    }
    std::vector<int> ids;
    std::vector<float> conf;
    std::vector<cv::Rect> boxes;
    {
      std::lock_guard l{ d->m };
      d->model.setInputSize(w, h);
      d->model.detect(bgr, ids, conf, boxes, static_cast<float>(min_confidence), 0.4f);
    }
    cv::Mat out(static_cast<int>(ids.size()), 6, CV_32S);
    for(int i{}; i < out.rows; ++i)
    {
      auto const b{ boxes[i] & cv::Rect{ 0, 0, m.cols, m.rows } };
      auto *row{ out.ptr<int>(i) };
      row[0] = ids[i];
      row[1] = static_cast<int>(std::lround(conf[i] * 1000));
      row[2] = b.x;
      row[3] = b.y;
      row[4] = b.width;
      row[5] = b.height;
    }
    return out;
  }

  int mat_int(cv::Mat const &m, int row, int col)
  {
    if(m.type() != CV_32S || row < 0 || col < 0 || row >= m.rows || col >= m.cols)
    {
      throw std::runtime_error{ "cvlab: no int element at " + std::to_string(row) + "," + std::to_string(col) };
    }
    return m.at<int>(row, col);
  }

  int mat_rows(cv::Mat const &m) { return m.rows; }

  cv::Mat mat_solid(int width, int height, int r, int g, int b)
  {
    if(width < 1 || height < 1)
    {
      throw std::runtime_error{ "cvlab: solid frame needs a positive size" };
    }
    return cv::Mat(height, width, CV_8UC3, cv::Scalar(b, g, r)).clone();
  }

  std::string version() { return CV_VERSION; }

  double now_seconds()
  {
    return std::chrono::duration<double>(std::chrono::steady_clock::now().time_since_epoch()).count();
  }

  void sleep_ms(int ms) { std::this_thread::sleep_for(std::chrono::milliseconds(ms)); }

  std::string snapshot_path(std::string const &dir)
  {
    using namespace std::chrono;
    std::filesystem::create_directories(dir);
    auto const now{ system_clock::now() };
    auto const seconds_part{ floor<seconds>(now) };
    auto const t{ system_clock::to_time_t(seconds_part) };
    std::tm local{};
    localtime_r(&t, &local);
    char name[40];
    auto const n{ std::strftime(name, sizeof name, "cvlab-%Y%m%d-%H%M%S", &local) };
    std::snprintf(name + n, sizeof name - n, "-%03d.png", int(duration_cast<milliseconds>(now - seconds_part).count()));
    return (std::filesystem::path(dir) / name).string();
  }

  bool write_test_video(std::string const &path, int width, int height, int frames, double fps)
  {
    cv::VideoWriter w{ path, cv::CAP_OPENCV_MJPEG,
                       cv::VideoWriter::fourcc('M', 'J', 'P', 'G'), fps, { width, height } };
    if(!w.isOpened())
    {
      return false;
    }
    for(int i{}; i < frames; ++i)
    {
      w.write(pattern_frame(width, height, i * 7));
    }
    return true;
  }
}

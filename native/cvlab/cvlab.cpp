// target/libcvlab.so: all OpenCV use lives here (see cvlab.hpp).
#include "cvlab/cvlab.hpp"

#include <opencv2/core.hpp>
#include <opencv2/imgproc.hpp>
#include <opencv2/objdetect.hpp>
#include <opencv2/videoio.hpp>
#include <opencv2/core/utils/logger.hpp>

#include <cmath>
#include <cstdint>
#include <cstdlib>
#include <memory>
#include <mutex>
#include <stdexcept>
#include <algorithm>
#include <string>
#include <unordered_map>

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
    struct camera_source : source
    {
      int index;
      cv::VideoCapture cap;
      camera_source(int index, cv::VideoCapture c) : index{ index }, cap{ std::move(c) } {}
      bool read_once(cv::Mat &out) { return cap.isOpened() && cap.read(out) && !out.empty(); }
      bool read(cv::Mat &out) override
      {
        if(read_once(out) || read_once(out))
        {
          return true;
        }
        cap.release();
        cap.open(index, cv::CAP_V4L2);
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

    // Copies: the QImage must not share the Mat's buffer.
    QImage to_qimage(cv::Mat const &mat)
    {
      switch(mat.type())
      {
        case CV_8UC1:
          return QImage(mat.data, mat.cols, mat.rows, static_cast<qsizetype>(mat.step),
                        QImage::Format_Grayscale8)
            .copy();
        case CV_8UC3:
          return QImage(mat.data, mat.cols, mat.rows, static_cast<qsizetype>(mat.step),
                        QImage::Format_BGR888)
            .copy();
        default:
          throw std::runtime_error{ "cvlab: unsupported Mat type " + std::to_string(mat.type()) };
      }
    }

    // Gray images stay one channel; everything else becomes BGR.
    cv::Mat to_mat(QImage const &img)
    {
      if(img.isNull())
      {
        throw std::runtime_error{ "cvlab: null image" };
      }
      if(img.format() == QImage::Format_Grayscale8)
      {
        return cv::Mat(img.height(), img.width(), CV_8UC1, const_cast<uchar *>(img.constBits()),
                       static_cast<size_t>(img.bytesPerLine()))
          .clone();
      }
      auto const i{ img.convertToFormat(QImage::Format_BGR888) };
      return cv::Mat(i.height(), i.width(), CV_8UC3, const_cast<uchar *>(i.constBits()),
                     static_cast<size_t>(i.bytesPerLine()))
        .clone();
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

  long long open_camera(int index)
  {
    cv::VideoCapture c{ index, cv::CAP_V4L2 };
    if(!c.isOpened())
    {
      throw std::runtime_error{ "cvlab: camera " + std::to_string(index) + " not available" };
    }
    return add(std::make_shared<camera_source>(index, std::move(c)));
  }

  long long open_file(QString const &path)
  {
    auto const p{ path.toStdString() };
    cv::VideoCapture c{ p };
    if(!c.isOpened())
    {
      throw std::runtime_error{ "cvlab: can't open video " + p };
    }
    return add(std::make_shared<capture_source>(std::move(c), true));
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

  QImage grab(long long id)
  {
    auto const s{ find(id) };
    cv::Mat f;
    {
      std::lock_guard l{ s->m };
      if(!s->read(f))
      {
        throw std::runtime_error{ "cvlab: source " + std::to_string(id) + " has no frame" };
      }
    }
    return to_qimage(f);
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

  QImage mat_view(cv::Mat const &m)
  {
    if((m.type() != CV_8UC1 && m.type() != CV_8UC3) || m.step % 4 != 0
       || reinterpret_cast<std::uintptr_t>(m.data) % 4 != 0)
    {
      return to_qimage(m);
    }
    return QImage(m.data, m.cols, m.rows, static_cast<qsizetype>(m.step),
                  m.type() == CV_8UC1 ? QImage::Format_Grayscale8 : QImage::Format_BGR888);
  }

  QImage mat_to_image(cv::Mat const &m) { return to_qimage(m); }
  cv::Mat image_to_mat(QImage const &img) { return to_mat(img); }
  bool mat_save(cv::Mat const &m, QString const &path) { return mat_view(m).save(path); }

  QString mat_pixel(cv::Mat const &m, int x, int y)
  {
    if(x < 0 || y < 0 || x >= m.cols || y >= m.rows)
    {
      throw std::runtime_error{ "cvlab: pixel outside the image" };
    }
    return mat_view(m).pixelColor(x, y).name();
  }

  // ---- QImage ops (the step 1-3 API): convert in, convert out -----------------------

  QImage gray(QImage const &img) { return to_qimage(mat_gray(to_mat(img))); }
  QImage blur(QImage const &img, int k) { return to_qimage(mat_blur(to_mat(img), k)); }
  QImage canny(QImage const &img, double lo, double hi)
  {
    return to_qimage(mat_canny(to_mat(img), lo, hi));
  }
  QImage threshold(QImage const &img, double t) { return to_qimage(mat_threshold(to_mat(img), t)); }

  // ---- detection ---------------------------------------------------------------------

  namespace
  {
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

  QString cascade_dir()
  {
    auto const *d{ std::getenv("CVLAB_CASCADES") };
    return d ? QString::fromLocal8Bit(d) : QString{};
  }

  cv::Mat detect_faces(cv::Mat const &m, QString const &cascade_path, int min_neighbors)
  {
    auto const c{ load_cascade(cascade_path.toStdString()) };
    cv::Mat small{ mat_gray(m) };
    double const f{ std::min(1.0, 320.0 / small.cols) };
    if(f < 1.0)
    {
      cv::resize(small, small, {}, f, f, cv::INTER_AREA);
    }
    cv::equalizeHist(small, small);
    std::vector<cv::Rect> found;
    {
      std::lock_guard l{ c->m };
      c->c.detectMultiScale(small, found, 1.1, std::max(1, min_neighbors), 0,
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

  QString version() { return QString::fromLatin1(CV_VERSION); }

  bool write_test_video(QString const &path, int width, int height, int frames, double fps)
  {
    cv::VideoWriter w{ path.toStdString(), cv::CAP_OPENCV_MJPEG,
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

// target/libcvlab.so: all OpenCV use lives here (see cvlab.hpp).
#include "cvlab/cvlab.hpp"

#include <opencv2/core.hpp>
#include <opencv2/imgproc.hpp>
#include <opencv2/videoio.hpp>
#include <opencv2/core/utils/logger.hpp>

#include <cmath>
#include <cstdlib>
#include <memory>
#include <mutex>
#include <stdexcept>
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
    return add(std::make_shared<capture_source>(std::move(c), false));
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

  QImage gray(QImage const &img)
  {
    auto const in{ to_mat(img) };
    if(in.channels() == 1)
    {
      return to_qimage(in);
    }
    cv::Mat out;
    cv::cvtColor(in, out, cv::COLOR_BGR2GRAY);
    return to_qimage(out);
  }

  QImage blur(QImage const &img, int k)
  {
    k = std::max(1, k) | 1;
    cv::Mat out;
    cv::GaussianBlur(to_mat(img), out, { k, k }, 0);
    return to_qimage(out);
  }

  QImage canny(QImage const &img, double lo, double hi)
  {
    cv::Mat out;
    cv::Canny(to_mat(img), out, lo, hi);
    return to_qimage(out);
  }

  QImage threshold(QImage const &img, double t)
  {
    cv::Mat out;
    cv::threshold(to_mat(img), out, t, 255, cv::THRESH_BINARY);
    return to_qimage(out);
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

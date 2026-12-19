#include "cvlab/qt_bridge.hpp"
#include <cstdint>
#include <stdexcept>

namespace cvlab::qt
{
  namespace
  {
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
  QImage grab_image(long long id) { return to_qimage(grab_mat(id)); }

  QImage image_gray(QImage const &img) { return to_qimage(mat_gray(to_mat(img))); }
  QImage image_blur(QImage const &img, int k) { return to_qimage(mat_blur(to_mat(img), k)); }
  QImage image_canny(QImage const &img, double lo, double hi)
  {
    return to_qimage(mat_canny(to_mat(img), lo, hi));
  }
  QImage image_threshold(QImage const &img, double t) { return to_qimage(mat_threshold(to_mat(img), t)); }
}

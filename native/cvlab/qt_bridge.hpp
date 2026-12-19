#pragma once
#include "cvlab/cvlab.hpp"
#include <QImage>

namespace cvlab::qt
{
  // Keep the Mat alive while painting: aligned frames share their buffer.
  QImage mat_view(cv::Mat const &m);
  QImage mat_to_image(cv::Mat const &m);
  cv::Mat image_to_mat(QImage const &img);
  QImage grab_image(long long id);
  QImage image_gray(QImage const &img);
  QImage image_blur(QImage const &img, int k);
  QImage image_canny(QImage const &img, double lo, double hi);
  QImage image_threshold(QImage const &img, double t);
}

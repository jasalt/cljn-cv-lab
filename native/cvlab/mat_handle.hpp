#pragma once
// cv::Mat as a resource handle, for ClojureNative only (needs jank's headers;
// libcvlab.so does not include this file). Mirrors cljn_qt/resource.hpp:
// the handle is an opaque box owning a heap copy of the Mat header. cv::Mat is
// reference counted, so copying one shares the pixels, and the atomic count
// makes it safe to release from any thread (the Boehm finalizer thread, or a
// worker handing frames to the GUI thread).
//
// Include this in one place per module graph: the specialization of
// convert<cv::Mat> must not be defined twice.
#include "cvlab/cvlab.hpp"
#include "cljn_qt/resource.hpp"

namespace jqt::res
{
  // Share the value counter, finalizer and holder with QImage/QByteArray:
  // r/live-count then counts Mats too.
  template <> constexpr char const *name<cv::Mat>() { return "cvlab/Mat"; }
}

namespace jank::runtime
{
  template <>
  struct convert<cv::Mat>
  {
    static object_ref into_object(cv::Mat const &v) { return jqt::res::own(v); }
    static cv::Mat from_object(object_ref o) { return jqt::res::get<cv::Mat>(o); }
  };
}

namespace cvlab
{
  // cljn-qt's release!/released? only know QImage and QByteArray.
  inline bool is_mat(jank::runtime::object_ref o) { return jqt::res::holder_of<cv::Mat>(o) != nullptr; }

  // Free the pixels now (when no other Mat shares them). False if already released.
  inline bool release(jank::runtime::object_ref o)
  {
    auto *h{ jqt::res::holder_of<cv::Mat>(o) };
    if(!h) jqt::conv::fail("a cvlab Mat", o);
    bool const freed{ jqt::res::free_value(h) };
    GC_reachable_here(&*jank::runtime::expect_object<jank::runtime::obj::opaque_box>(o));
    return freed;
  }

  inline bool released(jank::runtime::object_ref o)
  {
    auto *h{ jqt::res::holder_of<cv::Mat>(o) };
    if(!h) jqt::conv::fail("a cvlab Mat", o);
    bool const empty{ !std::atomic_load(&h->value) };
    GC_reachable_here(&*jank::runtime::expect_object<jank::runtime::obj::opaque_box>(o));
    return empty;
  }
}

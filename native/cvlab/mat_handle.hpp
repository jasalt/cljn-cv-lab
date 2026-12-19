#pragma once
// ClojureNative only. Each opaque box owns a Mat header, not a pixel copy.
#include "cvlab/cvlab.hpp"
#include <atomic>
#include <memory>
#include <stdexcept>
#include <gc/gc.h>
#include <jank/runtime/obj/opaque_box.hpp>

namespace cvlab::handle
{
  using jank::runtime::object_ref;
  using jank::runtime::obj::opaque_box;
  inline constexpr char type_name[]{ "cvlab/Mat" };
  inline std::atomic<long long> live{ 0 };

  struct holder
  {
    std::shared_ptr<cv::Mat const> value;
  };

  inline holder *holder_of(object_ref o)
  {
    if(o.get_type() != jank::runtime::object_type::opaque_box) return nullptr;
    auto box{ jank::runtime::expect_object<opaque_box>(o) };
    if(box->canonical_type != type_name) return nullptr;
    return static_cast<holder *>(box->data.data);
  }

  inline holder *checked(object_ref o)
  {
    auto *h{ holder_of(o) };
    if(!h) throw std::runtime_error{ "expected a cvlab/Mat" };
    return h;
  }

  inline bool clear(holder *h)
  {
    if(!std::atomic_exchange(&h->value, std::shared_ptr<cv::Mat const>{})) return false;
    --live;
    return true;
  }

  inline void finalize(void *, void *data)
  {
    auto *h{ static_cast<holder *>(data) };
    clear(h);
    delete h;
  }

  inline object_ref own(cv::Mat const &m)
  {
    auto *h{ new holder{ std::make_shared<cv::Mat>(m) } };
    ++live;
    auto box{ jank::runtime::make_box<opaque_box>(h, type_name) };
    GC_register_finalizer_no_order(GC_base(&*box), finalize, h, nullptr, nullptr);
    return box;
  }

  // Keep the box reachable until the shared ownership transfer is complete.
  inline std::shared_ptr<cv::Mat const> load(object_ref o)
  {
    auto value{ std::atomic_load(&checked(o)->value) };
    GC_reachable_here(&*jank::runtime::expect_object<opaque_box>(o));
    return value;
  }

  inline bool release(object_ref o)
  {
    bool const freed{ clear(checked(o)) };
    GC_reachable_here(&*jank::runtime::expect_object<opaque_box>(o));
    return freed;
  }
}

namespace jank::runtime
{
  template <>
  struct convert<cv::Mat>
  {
    static object_ref into_object(cv::Mat const &m) { return cvlab::handle::own(m); }
    static cv::Mat from_object(object_ref o)
    {
      auto value{ cvlab::handle::load(o) };
      if(!value) throw std::runtime_error{ "cvlab/Mat was released" };
      return *value;
    }
  };
}

namespace cvlab
{
  // Take an independent handle without copying pixels. Release may win the race.
  inline jank::runtime::object_ref retain(jank::runtime::object_ref o)
  {
    auto value{ handle::load(o) };
    if(value) return handle::own(*value);
    return jank::runtime::jank_nil;
  }

  inline bool is_mat(jank::runtime::object_ref o) { return handle::holder_of(o) != nullptr; }
  inline bool release(jank::runtime::object_ref o) { return handle::release(o); }
  inline bool released(jank::runtime::object_ref o) { return !handle::load(o); }
  inline long long live_count() { return handle::live.load(); }
  inline void collect()
  {
    for(int i{}; i < 3; ++i)
    {
      GC_gcollect();
      GC_invoke_finalizers();
    }
  }
}

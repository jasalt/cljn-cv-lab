#pragma once
#include <string>

// A namespace-scope object with a non-trivial destructor. Its dynamic
// initializer registers the destructor with __cxa_atexit(..., &__dso_handle).
namespace demo
{
  inline std::string greeting{ "hello" };
}

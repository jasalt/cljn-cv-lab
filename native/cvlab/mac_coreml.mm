// Core ML inference for libcvlab (macOS only): loads a YOLO-style .mlpackage
// or .mlmodelc and returns the raw output tensor. Letterboxing, decoding and
// NMS stay in cvlab.cpp, so this file has no OpenCV in it.
//
// Built without ARC (like mac_camera.mm): objects are retained by hand.

#import <CoreML/CoreML.h>
#import <CoreVideo/CoreVideo.h>
#import <Foundation/Foundation.h>
#include <cstdint>
#include <cstring>
#include <stdexcept>
#include <string>
#include <vector>

namespace
{
  struct coreml_model
  {
    MLModel *model;
    NSString *input;
    NSString *output;
    int size;
  };

  std::string describe(NSError *e)
  {
    return e ? std::string([[e localizedDescription] UTF8String]) : std::string{ "unknown error" };
  }
}

// Returns an opaque handle (never null) and the square input size in pixels.
// units: "all", "gpu", "ne" or "cpu". A .mlpackage is compiled on load into
// the temporary directory and used from there. Do not keep the compiled copy
// next to the package: under nono the ANE compiler service can read it from
// the temporary directory but not from the project tree, and Core ML then falls
// back silently (about 150 ms per frame instead of 24 ms at 960).
void *cvlab_coreml_load(std::string const &path, std::string const &units, int &size)
{
  @autoreleasepool
  {
    NSError *err = nil;
    NSString *p = [NSString stringWithUTF8String:path.c_str()];
    NSFileManager *fm = [NSFileManager defaultManager];
    if(![fm fileExistsAtPath:p])
      throw std::runtime_error{ "cvlab: no Core ML model at " + path };
    NSURL *url = [NSURL fileURLWithPath:p];
    if([p hasSuffix:@".mlpackage"])
    {
      url = [MLModel compileModelAtURL:url error:&err];
      if(!url)
        throw std::runtime_error{ "cvlab: can't compile " + path + ": " + describe(err) };
    }
    MLModelConfiguration *cfg = [[[MLModelConfiguration alloc] init] autorelease];
    if(units == "gpu") cfg.computeUnits = MLComputeUnitsCPUAndGPU;
    else if(units == "ne") cfg.computeUnits = MLComputeUnitsCPUAndNeuralEngine;
    else if(units == "cpu") cfg.computeUnits = MLComputeUnitsCPUOnly;
    else if(units == "all") cfg.computeUnits = MLComputeUnitsAll;
    else throw std::runtime_error{ "cvlab: unknown Core ML units '" + units + "' (all, gpu, ne, cpu)" };
    MLModel *model = [MLModel modelWithContentsOfURL:url configuration:cfg error:&err];
    if(!model)
      throw std::runtime_error{ "cvlab: can't load " + path + ": " + describe(err) };

    NSString *input = nil;
    NSString *output = nil;
    int side = 0;
    for(NSString *name in model.modelDescription.inputDescriptionsByName)
    {
      MLFeatureDescription *d = model.modelDescription.inputDescriptionsByName[name];
      if(d.type == MLFeatureTypeImage && d.imageConstraint.pixelsWide == d.imageConstraint.pixelsHigh)
      {
        input = name;
        side = (int)d.imageConstraint.pixelsWide;
      }
    }
    for(NSString *name in model.modelDescription.outputDescriptionsByName)
    {
      if(model.modelDescription.outputDescriptionsByName[name].type == MLFeatureTypeMultiArray)
        output = name;
    }
    if(!input || !output || side < 32)
      throw std::runtime_error{ "cvlab: " + path + " needs one square image input and a multi-array output" };

    auto *h = new coreml_model{ [model retain], [input retain], [output retain], side };
    size = side;
    return h;
  }
}

void cvlab_coreml_free(void *handle)
{
  auto *h = static_cast<coreml_model *>(handle);
  if(!h) return;
  [h->model release];
  [h->input release];
  [h->output release];
  delete h;
}

// bgra: size*size*4 bytes. Output tensor must be [1, rows, cols] (YOLOv8/11
// style, rows = 4 + classes); it is written to out as rows*cols floats.
void cvlab_coreml_predict(void *handle, uint8_t const *bgra, std::vector<float> &out, int &rows, int &cols)
{
  auto *h = static_cast<coreml_model *>(handle);
  @autoreleasepool
  {
    CVPixelBufferRef pb = nullptr;
    if(CVPixelBufferCreate(kCFAllocatorDefault, h->size, h->size, kCVPixelFormatType_32BGRA, nullptr, &pb) != kCVReturnSuccess)
      throw std::runtime_error{ "cvlab: can't allocate a Core ML input buffer" };
    CVPixelBufferLockBaseAddress(pb, 0);
    auto *dst = static_cast<uint8_t *>(CVPixelBufferGetBaseAddress(pb));
    size_t const stride = CVPixelBufferGetBytesPerRow(pb);
    for(int y = 0; y < h->size; ++y)
      std::memcpy(dst + y * stride, bgra + static_cast<size_t>(y) * h->size * 4, static_cast<size_t>(h->size) * 4);
    CVPixelBufferUnlockBaseAddress(pb, 0);

    NSError *err = nil;
    MLFeatureValue *fv = [MLFeatureValue featureValueWithPixelBuffer:pb];
    MLDictionaryFeatureProvider *in = [[[MLDictionaryFeatureProvider alloc] initWithDictionary:@{ h->input : fv } error:&err] autorelease];
    id<MLFeatureProvider> result = in ? [h->model predictionFromFeatures:in error:&err] : nil;
    CVPixelBufferRelease(pb);
    if(!result)
      throw std::runtime_error{ "cvlab: Core ML prediction failed: " + describe(err) };

    MLMultiArray *a = [[result featureValueForName:h->output] multiArrayValue];
    if(!a || a.shape.count != 3 || [a.shape[0] integerValue] != 1)
      throw std::runtime_error{ "cvlab: Core ML output is not [1, rows, cols]" };
    rows = (int)[a.shape[1] integerValue];
    cols = (int)[a.shape[2] integerValue];
    long const s1 = [a.strides[1] integerValue];
    long const s2 = [a.strides[2] integerValue];
    out.resize(static_cast<size_t>(rows) * cols);
    void const *data = a.dataPointer;
    if(a.dataType == MLMultiArrayDataTypeFloat16)
    {
      auto const *src = static_cast<__fp16 const *>(data);
      for(int r = 0; r < rows; ++r)
        for(int c = 0; c < cols; ++c)
          out[static_cast<size_t>(r) * cols + c] = static_cast<float>(src[r * s1 + c * s2]);
    }
    else if(a.dataType == MLMultiArrayDataTypeFloat32)
    {
      auto const *src = static_cast<float const *>(data);
      for(int r = 0; r < rows; ++r)
        for(int c = 0; c < cols; ++c)
          out[static_cast<size_t>(r) * cols + c] = src[r * s1 + c * s2];
    }
    else
      throw std::runtime_error{ "cvlab: Core ML output must be float16 or float32" };
  }
}

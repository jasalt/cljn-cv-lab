// macOS camera index remapping for libcvlab.
//
// OpenCV's AVFoundation backend opens cameras by an index over all video and
// muxed devices sorted by uniqueID, which is arbitrary: a Continuity Camera
// from an iPhone can sort before the MacBook's own camera. cvlab instead
// offers built-in cameras first, so camera 0 is the machine's own.

#import <AVFoundation/AVFoundation.h>
#import <Foundation/Foundation.h>
#include <string>
#include <vector>

static NSArray *cvlab_devices()
{
  // Same list and ordering OpenCV uses (cap_avfoundation_mac.mm): video
  // devices, then muxed devices, sorted by uniqueID.
  NSMutableArray *devices = [NSMutableArray arrayWithArray:
      [[AVCaptureDevice devicesWithMediaType:AVMediaTypeVideo]
          arrayByAddingObjectsFromArray:
              [AVCaptureDevice devicesWithMediaType:AVMediaTypeMuxed]]];
  [devices sortUsingComparator:^NSComparisonResult(AVCaptureDevice *a, AVCaptureDevice *b) {
    return [a.uniqueID compare:b.uniqueID];
  }];
  return devices;
}

// Camera indices in cvlab's order: built-in cameras first, then external
// ones (Continuity Camera, USB). Index N in this order is cvlab camera N.
static std::vector<int> cvlab_order(NSArray *devices)
{
  std::vector<int> builtin;
  std::vector<int> external;
  for(NSUInteger i = 0; i < devices.count; i++)
  {
    AVCaptureDevice *d = devices[i];
    if([d hasMediaType:AVMediaTypeVideo])
    {
      if([d.deviceType isEqualToString:AVCaptureDeviceTypeBuiltInWideAngleCamera])
        builtin.push_back((int)i);
      else
        external.push_back((int)i);
    }
  }
  std::vector<int> order;
  order.reserve(builtin.size() + external.size());
  order.insert(order.end(), builtin.begin(), builtin.end());
  order.insert(order.end(), external.begin(), external.end());
  return order;
}

int cvlab_camera_remap(int index)
{
  NSAutoreleasePool *pool = [[NSAutoreleasePool alloc] init];
  int resolved = -1;
  @try
  {
    std::vector<int> order = cvlab_order(cvlab_devices());
    if(index >= 0 && (size_t)index < order.size())
      resolved = order[index];
  }
  @catch(id) { resolved = -1; }
  [pool drain];
  return resolved;
}

std::vector<std::string> cvlab_camera_names()
{
  NSAutoreleasePool *pool = [[NSAutoreleasePool alloc] init];
  std::vector<std::string> names;
  @try
  {
    NSArray *devices = cvlab_devices();
    for(int i : cvlab_order(devices))
    {
      AVCaptureDevice *d = devices[i];
      names.push_back(std::string([d.localizedName UTF8String]));
    }
  }
  @catch(id) { names.clear(); }
  [pool drain];
  return names;
}

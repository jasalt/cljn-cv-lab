import sys, time, resource, numpy as np, coremltools as ct
from PIL import Image
sz, unit = sys.argv[1], sys.argv[2]
m = ct.models.MLModel(f'yolo11s-{sz}-fp16.mlpackage', compute_units=getattr(ct.ComputeUnit, unit))
d = m.get_spec().description.input[0]; t = d.type.imageType
img = Image.fromarray(np.random.randint(0, 255, (t.height, t.width, 3), dtype=np.uint8))
m.predict({d.name: img})
r0 = resource.getrusage(resource.RUSAGE_SELF); w0 = time.perf_counter()
n = 0
while time.perf_counter() - w0 < 8: m.predict({d.name: img}); n += 1
r1 = resource.getrusage(resource.RUSAGE_SELF); w = time.perf_counter() - w0
cpu = (r1.ru_utime - r0.ru_utime) + (r1.ru_stime - r0.ru_stime)
print(f'{unit:12s} {sz:>5s} {n/w:5.1f} fps  process CPU {100*cpu/w:4.0f}% of one core  => {1000*cpu/n:4.1f} CPU-ms/frame', flush=True)

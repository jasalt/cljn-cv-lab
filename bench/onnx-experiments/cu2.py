import sys, time, numpy as np, coremltools as ct
from PIL import Image
sz, unit, n = sys.argv[1], sys.argv[2], int(sys.argv[3]) if len(sys.argv) > 3 else 40
t0 = time.perf_counter()
m = ct.models.MLModel(f'yolo11s-{sz}{sys.argv[4] if len(sys.argv)>4 else ""}.mlpackage', compute_units=getattr(ct.ComputeUnit, unit))
d = m.get_spec().description.input[0]; t = d.type.imageType
img = Image.fromarray(np.random.randint(0, 255, (t.height, t.width, 3), dtype=np.uint8))
m.predict({d.name: img}); cold = time.perf_counter() - t0
ts = []
for _ in range(n):
    s = time.perf_counter(); m.predict({d.name: img}); ts.append(time.perf_counter() - s)
print(f'{unit:12s} {sz:>5s} cold {cold:5.1f}s  median {1000*np.median(ts):5.0f} ms  p95 {1000*np.percentile(ts,95):5.0f} ms  {1/np.median(ts):5.1f} fps', flush=True)

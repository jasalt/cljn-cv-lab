import cv2,sys,time,numpy as np
sys.path.insert(0,'.'); import yolox
from ultralytics import YOLO
v=cv2.VideoCapture('../recordings/fixture-1/fnn.ts')
for _ in range(3500): v.grab()
fr=[v.read()[1] for _ in range(30)]
def bench(name,f,n=30):
    f(fr[0]); f(fr[1])
    t=[]
    for im in fr[:n]:
        s=time.perf_counter(); f(im); t.append(time.perf_counter()-s)
    print(f'{name:28s} median {1000*np.median(t):5.0f} ms  p95 {1000*np.percentile(t,95):5.0f} ms  => {1/np.median(t):4.1f} fps',flush=True)
for mn in ('yolo11s','yolov8s'):
    m=YOLO(mn+'.pt')
    for dev in ('cpu','mps'):
        for sz in (640,960,1280):
            try: bench(f'{mn} {dev} {sz}',lambda im:m.predict(im,imgsz=sz,conf=0.25,classes=[0,1,2,3,5,7],verbose=False,device=dev))
            except Exception as e: print(mn,dev,sz,'failed',str(e)[:80]); break
for mn in ('yolox_s','yolox_m'):
    net=yolox.load(mn+'.onnx')
    for sz in (640,960):
        bench(f'{mn} opencv-cpu {sz}',lambda im:yolox.detect(net,im,sz))

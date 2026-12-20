import cv2,time,collections,sys
from ultralytics import YOLO
im=cv2.resize(cv2.imread('../../docs/img/multicam-fnn-0s.jpg'),(1280,720))
for name in sys.argv[1:]:
    m=YOLO(name+'.pt')
    for sz in (640,1280,1920):
        t=time.time(); r=m.predict(im,imgsz=sz,conf=0.25,classes=[0,1,2,3,5,7],verbose=False,device='cpu')[0]; dt=time.time()-t
        print(name,sz,dict(collections.Counter(m.names[int(c)] for c in r.boxes.cls)),round(dt,2),'s',flush=True)

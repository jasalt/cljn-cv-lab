import cv2,sys,collections
sys.path.insert(0,'.'); import yolox
from ultralytics import YOLO
im=cv2.imread('../../docs/img/multicam-fnn-0s.jpg')
crops={'right-crowd':im[300:700,1000:1490],'left-crowd':im[250:550,0:400],'top-crowd':im[150:330,540:960]}
def up(c,k=3): return cv2.resize(c,None,fx=k,fy=k,interpolation=cv2.INTER_CUBIC)
yx=yolox.load('yolox_m.onnx')
for conf in (0.25,0.1):
  for name,c in crops.items():
    c=up(c)
    out=[]
    for mn in ('yolov8s','yolo11s','yolov8x'):
        m=YOLO(mn+'.pt'); r=m.predict(c,imgsz=1280,conf=conf,classes=[0],verbose=False,device='cpu')[0]; out.append((mn,len(r.boxes)))
    d=yolox.detect(yx,c,1280,conf); out.append(('yolox_m',sum(1 for x in d if x[0]=='person')))
    print(conf,name,out,flush=True)

import cv2
from ultralytics import YOLO
im=cv2.resize(cv2.imread('../../docs/img/multicam-fnn-0s.jpg'),(1280,720))
for mn in ('yolov8s','yolov8x'):
    m=YOLO(mn+'.pt')
    for sz in (1280,1920):
        r=m.predict(im,imgsz=sz,conf=0.15,classes=[25],verbose=False,device='cpu')[0]; print(mn,sz,'umbrellas',len(r.boxes),flush=True)
        if mn=='yolov8x' and sz==1920:
            for b in r.boxes.xyxy.tolist(): cv2.rectangle(im,(int(b[0]),int(b[1])),(int(b[2]),int(b[3])),(0,255,255),1)
            cv2.imwrite('umb.jpg',im)

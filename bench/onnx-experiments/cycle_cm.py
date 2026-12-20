# usage: cycle.py <kind> <model> <size> ; writes ../replays/<kind>-<model>-<size>.edn for frames 3228..6827 step 3
import cv2,sys,time,numpy as np
kind,model,size=sys.argv[1],sys.argv[2],int(sys.argv[3])
CL={'person':':person','bicycle':':bicycle','car':':car','motorcycle':':motorcycle','bus':':bus','truck':':truck'}
if kind=='yolox':
    sys.path.insert(0,'.'); import yolox; net=yolox.load(model+'.onnx'); det=lambda im:yolox.detect(net,im,size)
else:
    from ultralytics import YOLO; m=YOLO(model+'.mlpackage',task='detect')
    def det(im):
        r=m.predict(im,imgsz=size,conf=0.25,classes=[0,1,2,3,5,7],verbose=False,device='cpu')[0]
        return [(m.names[int(c)],float(p),*map(float,(b[0],b[1],b[2]-b[0],b[3]-b[1]))) for c,p,b in zip(r.boxes.cls,r.boxes.conf,r.boxes.xyxy.tolist())]
v=cv2.VideoCapture('../recordings/fixture-1/fnn.ts')
for _ in range(3228): v.grab()
out=open(f'../replays/{kind}-{model}.edn','w'); tt=[]
for i in range(3228,6828):
    ok,im=v.read()
    if not ok: break
    if (i-3228)%3: continue
    # grab 3 frames, retrieve last? keep frame i: re-seek simpler
    t=time.time(); d=det(im); tt.append(time.time()-t)
    objs=' '.join('{:class %s :confidence %.3f :x %d :y %d :width %d :height %d :center [%.5f %.5f] :anchor [%.5f %.5f]}'%(CL[c],p,x,y,w,h,(x+w/2)/1280,(y+h/2)/720,(x+w/2)/1280,(y+h)/720) for c,p,x,y,w,h in d)
    out.write('{:generation 1 :acquired-ms %d :objects [%s]}\n'%(round(i/30*1000),objs))
print(kind,model,size,'median ms',round(1000*float(np.median(tt))),'p95',round(1000*float(np.percentile(tt,95))),'frames',len(tt))

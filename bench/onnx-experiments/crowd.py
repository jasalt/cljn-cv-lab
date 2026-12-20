import cv2,sys,time,collections; sys.path.insert(0,'.'); import yolox
im=cv2.imread('../../docs/img/multicam-fnn-0s.jpg'); im=cv2.resize(im,(1280,720))
for m in ('yolox_s','yolox_m','yolox_x'):
    net=yolox.load(m+'.onnx')
    for size in (640,960,1280):
        t=time.time(); d=yolox.detect(net,im,size); dt=time.time()-t
        print(m,size,dict(collections.Counter(x[0] for x in d)),round(dt,2),'s',flush=True)

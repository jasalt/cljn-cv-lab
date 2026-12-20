import cv2, numpy as np, sys
COCO={0:'person',1:'bicycle',2:'car',3:'motorcycle',5:'bus',7:'truck'}
def load(path): return cv2.dnn.readNetFromONNX(path)
def grids(size):
    g=[];s=[]
    for st in (8,16,32):
        n=size//st; xv,yv=np.meshgrid(np.arange(n),np.arange(n)); g.append(np.stack((xv,yv),2).reshape(-1,2)); s.append(np.full((n*n,1),st))
    return np.concatenate(g),np.concatenate(s)
def detect(net,img,size=640,conf=0.25,nms=0.45):
    h,w=img.shape[:2]; r=min(size/h,size/w)
    pad=np.full((size,size,3),114,np.uint8); rs=cv2.resize(img,(int(w*r),int(h*r))); pad[:rs.shape[0],:rs.shape[1]]=rs
    net.setInput(cv2.dnn.blobFromImage(pad,1.0,(size,size),swapRB=False))
    o=net.forward()[0]; g,s=grids(size)
    xy=(o[:,:2]+g)*s; wh=np.exp(o[:,2:4])*s
    sc=o[:,4:5]*o[:,5:]; cls=sc.argmax(1); cf=sc.max(1)
    out=[]
    for c in COCO:
        m=(cls==c)&(cf>conf)
        if not m.any(): continue
        b=np.concatenate([xy[m]-wh[m]/2,wh[m]],1)/r
        k=cv2.dnn.NMSBoxes(b.tolist(),cf[m].tolist(),conf,nms)
        for i in np.array(k).reshape(-1): out.append((COCO[c],float(cf[m][i]),*map(float,b[i])))
    return out

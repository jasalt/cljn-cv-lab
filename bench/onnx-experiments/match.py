import sys
VEH={'car','truck','bus','motorcycle'}
agn=len(sys.argv)>1
truth=[(112.2,'+','car'),(114.2,'+','car'),(118.0,'-','car'),(122.2,'-','truck'),(126.0,'-','car'),(140.1,'-','car'),(196.5,'-','car'),(198.8,'-','car'),(204.4,'-','car'),(206.8,'-','truck')]
ev=[(float(a),b,c) for a,b,c in (l.split() for l in sys.stdin if l.strip())]
used=set();hit=0;fa=[]
for t,d,c in ev:
    m=[i for i,x in enumerate(truth) if i not in used and x[1]==d and (x[2]==c or (agn and c in VEH)) and abs(x[0]-t)<=1.0]
    if m: used.add(m[0]);hit+=1
    else: fa.append((t,d,c))
print(f'hits {hit}/10 false {len(fa)} {fa} missed {[truth[i][0] for i in range(10) if i not in used]}')

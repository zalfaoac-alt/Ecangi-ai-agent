# graph criteria by explicit path enumeration; deterministic counterfactuals by enumeration; contradictory facts by SciPy HiGHS
import random,itertools,json,sys,numpy as np
from scipy.optimize import linprog
r=random.Random(int(sys.argv[1]));N=int(sys.argv[2]);fo=open(sys.argv[3],'w');n=0
def put(kind,truth,form):
    global n
    fo.write(json.dumps({'id':n,'kind':kind,'truth':truth,'form':form})+'\n');n+=1
def desc(E,v):
    s=set();st=[v]
    while st:
        a=st.pop()
        for x,y in E:
            if x==a and y not in s:s.add(y);st.append(y)
    return s
def dsep(E,a,b,z):
    adj={}
    for x,y in E: adj.setdefault(x,[]).append((y,1)); adj.setdefault(y,[]).append((x,0))
    de={v:desc(E,v)|{v} for v in adj}
    def go(path,lastout):
        v=path[-1]
        if v==b: return True
        for w,out in adj.get(v,[]):
            if w in path: continue
            if len(path)>1:
                coll=lastout and not out
                if coll and not(de[v]&z): continue
                if not coll and v in z: continue
            if go(path+[w],out): return True
        return False
    return not go([a],None)
def dag(vs,d):
    t=vs[:];r.shuffle(t);return [(a,b) for i,a in enumerate(t) for b in t[i+1:] if r.random()<d]
for _ in range(N):
    vs=['X','Y','A','B','C','D','E'][:r.randint(2,7)];E=dag(vs,r.choice([.25,.4,.6]));oth=vs[2:]
    sub=lambda:set(r.sample(oth,r.randint(0,len(oth))))
    hid=set(r.sample(oth,min(len(oth),r.choice([0,0,1]))))
    def bd(z): return not(z&desc(E,'X')) and dsep([e for e in E if e[0]!='X'],'X','Y',z)
    for k in ['SEPARATED','BACKDOOR','BACKDOOR2','COLLIDER','CAUSAL_PATH']:
        z=sub();q={'kind':k[:8] if k=='BACKDOOR2' else k,'cause':'X','outcome':'Y','comparison':'GT','threshold':0}
        if k!='CAUSAL_PATH': q['adjust']=sorted(z)
        if k=='SEPARATED':t=dsep(E,'X','Y',z)
        if k=='BACKDOOR':t=bd(z)
        if k=='BACKDOOR2': a=sub();q['alternative']=sorted(a);t=bd(z) if bd(z)!=bd(a) else None
        if k=='COLLIDER':t=dsep(E,'X','Y',set()) and not dsep(E,'X','Y',z)
        if k=='CAUSAL_PATH':t='Y' in desc(E,'X')
        put(k,None if t is None else 'yes' if t else 'no',{'variables':vs,'arrows':E,'hidden':sorted(hid),'probabilities':[],'query':q})
def asg(ns): return [dict(zip(ns,c)) for c in itertools.product((0,1),repeat=len(ns))]
for _ in range(N):
    vs=['X','Y','A','B','C'][:r.randint(2,5)];E=[e for e in dag(vs,.5)];pa={v:sorted(a for a,b in E if b==v) for v in vs}
    if any(len(p)>3 for p in pa.values()): continue
    fn={v:{tuple(a.values()):r.randrange(2) for a in asg(pa[v])} for v in vs}
    roots=[v for v in vs if not pa[v]];pr={v:r.choice([None,None,0.,1.,.3]) for v in roots}
    fs=[{'event':{v:1},'given':a,'p':float(fn[v][tuple(a.values())]),'radius':0} for v in vs if pa[v] for a in asg(pa[v])]
    fs+=[{'event':{v:1},'given':{},'p':pr[v],'radius':0} for v in roots if pr[v] is not None]
    if r.random()<.25 and fs: fs.pop(r.randrange(len(fs)));cut=True
    else: cut=False
    r.shuffle(fs)
    def run(w,do):
        w={**w,**do}
        while len(w)<len(vs):
            for v in vs:
                if v not in w and all(p in w for p in pa[v]): w[v]=fn[v][tuple(w[p] for p in pa[v])]
        return w
    known={f_['event'] and list(f_['event'])[0]:f_['p'] for f_ in fs if not f_['given']}
    ev={v:r.randrange(2) for v in r.sample(vs,r.randint(0,len(vs)))};x=r.randrange(2);res=set()
    for w in asg(roots):
        if any(known.get(v)==1-w[v] for v in roots if known.get(v) in(0.,1.)): continue
        if all(run(w,{})[k]==v for k,v in ev.items()): res.add(run(w,{'X':x})['Y'])
    t=None if len(res)!=1 else 'yes' if res.pop() else 'no'
    put('CF_CUT' if cut else 'CF',t,{'variables':vs,'arrows':E,'hidden':[],'probabilities':fs,'query':{'kind':'COUNTERFACTUAL','cause':'X','outcome':'Y','given':ev,'intervention':x,'comparison':'EQ','threshold':1}})
for _ in range(N):
    vs=['X','Y','A','B'][:r.randint(2,4)];cs=asg(vs);w=np.array([r.random()**3 for _ in cs]);w/=w.sum()
    mk=lambda e:np.array([float(all(c[k]==v for k,v in e.items())) for c in cs])
    fs=[];seen=set();rad=r.choice([0,.005,.02])
    for _ in range(r.randint(2,10)):
        c=r.sample(vs,r.randint(1,len(vs)));m=r.randint(1,len(c));e={k:r.randrange(2) for k in c[:m]};g={k:r.randrange(2) for k in c[m:]}
        if json.dumps([e,g],sort_keys=True) in seen: continue
        seen.add(json.dumps([e,g],sort_keys=True));p=float(mk({**e,**g})@w/(mk(g)@w))
        fs.append({'event':e,'given':g,'p':round(p,2) if rad else p,'radius':rad})
    for f in r.sample(fs,min(len(fs),r.choice([0,1,2]))): f['p']=r.choice([0.,1.,.05,.95])
    A=[]
    for f in fs:
        a=mk({**f['event'],**f['given']});d=mk(f['given']);A+=[a-min(1,f['p']+f['radius'])*d,max(0,f['p']-f['radius'])*d-a]
    # largest slack: a clear contradiction only counts when even a small loosening does not help
    s=linprog(np.zeros(len(cs)),A_ub=np.array(A),b_ub=np.full(len(A),1e-6),A_eq=[np.ones(len(cs))],b_eq=[1],bounds=(0,None),method='highs')
    s0=linprog(np.zeros(len(cs)),A_ub=np.array(A),b_ub=np.zeros(len(A)),A_eq=[np.ones(len(cs))],b_eq=[1],bounds=(0,None),method='highs')
    k='IMPOSSIBLE' if s.status==2 else 'POSSIBLE' if s0.status==0 else 'EDGE'
    put(k,None,{'variables':vs,'arrows':[],'hidden':[],'probabilities':fs,'query':{'kind':'ATE','cause':'X','outcome':'Y','comparison':'GT','threshold':0}})

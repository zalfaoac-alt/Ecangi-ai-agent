# Independent oracle: exact enumeration of random causal models, twin worlds for counterfactual quantities.
import random,itertools,json,sys
seed=int(sys.argv[1]);N=int(sys.argv[2]);r=random.Random(seed)
def order(vs,pa):
    out=[]
    while len(out)<len(vs):
        for v in vs:
            if v not in out and all(p in out for p in pa[v]): out.append(v)
    return out
def model(obsn,hidn):
    vs=['X','Y']+['Z','M','W','V'][:obsn-2]+['U','T'][:hidn]
    top=vs[:]; r.shuffle(top)
    if r.random()<.8:
        if top.index('X')>top.index('Y'):
            i,j=top.index('X'),top.index('Y'); top[i],top[j]=top[j],top[i]
    hid=set(vs)&{'U','T'}
    dens=r.choice([.3,.5,.7]); pa={v:[] for v in vs}
    for i,a in enumerate(top):
        for b in top[i+1:]:
            if len(pa[b])<3 and r.random()<dens and not(b in hid and a not in hid and r.random()<.8): pa[b].append(a)
    style=r.choice(['any','any','sharp','close'])
    def p():
        if style=='sharp' and r.random()<.35: return float(r.randrange(2))
        if style=='close': return r.uniform(.4,.6)
        return r.uniform(.02,.98)
    cpt={v:{c:p() for c in itertools.product((0,1),repeat=len(pa[v]))} for v in vs}
    return vs,hid,pa,cpt,order(vs,pa)
def joint(m,do={}):
    vs,hid,pa,cpt,o=m; rows=[({},1.0)]
    for v in o:
        n=[]
        for w,q in rows:
            if v in do: n.append(({**w,v:do[v]},q)); continue
            p=cpt[v][tuple(w[a] for a in pa[v])]
            if p>0:n.append(({**w,v:1},q*p))
            if p<1:n.append(({**w,v:0},q*(1-p)))
        rows=n
    return rows
def P(rows,e,g={}):
    d=sum(q for w,q in rows if all(w[k]==v for k,v in g.items()))
    if d<=1e-13: return None
    return sum(q for w,q in rows if all(w[k]==v for k,v in g.items()) and all(w[k]==v for k,v in e.items()))/d
def twin(m,do1,do2,copy=()):
    "pairs of worlds sharing the noise of every node; nodes in copy take in world 2 the value of world 1"
    vs,hid,pa,cpt,o=m; rows=[({},{},1.0)]
    for v in o:
        n=[]
        for a,b,q in rows:
            def pr(w,do): return float(do[v]) if v in do else cpt[v][tuple(w[k] for k in pa[v])]
            p1=pr(a,do1); p2=None if v in copy else pr(b,do2)
            if p2 is None: opts=[(1,1,p1),(0,0,1-p1)]
            else: opts=[(1,1,min(p1,p2)),(1,0,max(0,p1-p2)),(0,1,max(0,p2-p1)),(0,0,1-max(p1,p2))]
            n+=[({**a,v:s},{**b,v:t},q*w) for s,t,w in opts if w>0]
        rows=n
    return rows
def yx(m,x): return P(joint(m,{'X':x}),{'Y':1})
def truth(m,j,q):
    k=q['kind']
    if k=='MARGINAL': return P(j,{'Y':1},q.get('given',{}))
    if k=='ASSOCIATION':
        a=P(j,{'Y':1},{**q['given'],'X':1}); b=P(j,{'Y':1},{**q['given'],'X':0})
        return None if a is None or b is None else a-b
    if k=='ATE': return yx(m,1)-yx(m,0)
    if k=='ETT':
        t=twin(m,{},{'X':0}); d=sum(q for a,b,q in t if a['X']==1)
        return None if d<1e-13 else sum(q*(a['Y']-b['Y']) for a,b,q in t if a['X']==1)/d
    M=set(q.get('mediators',[q.get('mediator')])); y00=yx(m,0)
    if k=='NIE': t=twin(m,{'X':1},{'X':0},M); return sum(q*b['Y'] for a,b,q in t)-y00
    t=twin(m,{'X':0},{'X':1},M); return sum(q*b['Y'] for a,b,q in t)-y00
def facts(m,j,q):
    vs,hid,pa,cpt,o=m; seen={}
    names=[v for v in vs if v not in hid or r.random()<.1]
    mode=r.choice(['rich','cond','random']); rad=r.choice([0,.005,.005,.05])
    want=[]
    def rows(ns): return [dict(zip(ns,c)) for c in itertools.product((0,1),repeat=len(ns))]
    obs=[v for v in vs if v not in hid]; oth=[v for v in obs if v not in 'XY']
    if mode=='rich':
        for s in [s for n in range(len(oth)+1) for s in itertools.combinations(oth,n)]:
            if r.random()<.75:
                want+=[({'Y':1},{**z,'X':x}) for z in rows(s) for x in (0,1)]
            for z in rows(s):
                if z:
                    if r.random()<.6: want.append((z,{}))
                    want+=[(z,{'X':x}) for x in (0,1) if r.random()<.8]
        if r.random()<.8: want.append(({'X':1},{}))
    if mode=='cond':
        for v in obs:
            ps=[p for p in pa[v] if p not in hid]; want+=[({v:r.randrange(2) if r.random()<.2 else 1},z) for z in rows(ps)]
        want+=[(z,{}) for z in rows(oth[:2]) if z]
    for _ in range(r.randint(0,10) if mode!='random' else r.randint(3,25)):
        c=r.sample(names,r.randint(1,min(4,len(names)))); n=1 if r.random()<.7 else min(2,len(c))
        want.append(({k:r.randrange(2) for k in c[:n]},{k:r.randrange(2) for k in c[n:]}))
    if r.random()<.3: want=[w for w in want if r.random()<.85]
    out=[]
    for e,g in want:
        key=json.dumps([e,g],sort_keys=True)
        if key in seen: continue
        seen[key]=1; p=P(j,e,g)
        if p is None: continue
        p=min(1,max(0,p)); f={'event':e,'given':g,'p':p,'radius':0}
        if rad and p not in(0.,1.): f={'event':e,'given':g,'p':round(p,2 if rad==.005 else 1),'radius':rad}
        out.append(f)
    r.shuffle(out); return out[:250]
i=0
with open(sys.argv[3],'w') as fo:
  while i<N:
    m=model(r.randint(2,5),r.choice([0,0,1,1,2])); vs,hid,pa,cpt,o=m
    if r.random()<.35: # the three patterns with a mediator only
        vs=['X','M','Y']+(['U'] if r.random()<.6 else []); hid={'U'}&set(vs)
        pa={'X':['U'] if hid else [],'M':['X'],'Y':['M']+(['U'] if hid else [])+(['X'] if not hid and r.random()<.6 else [])}
        if hid: pa['U']=[]
        cpt={v:{c:r.uniform(.02,.98) for c in itertools.product((0,1),repeat=len(pa[v]))} for v in vs}; m=(vs,hid,pa,cpt,order(vs,pa))
    j=joint(m); obs=[v for v in vs if v not in hid]; oth=[v for v in obs if v not in 'XY']
    fs=facts(m,j,None)
    for k in ['MARGINAL','ASSOCIATION','ATE','ETT','NDE','NIE']:
        q={'kind':k,'outcome':'Y'}
        if k!='MARGINAL': q['cause']='X'
        giv={v:r.randrange(2) for v in r.sample(oth,r.randint(0,len(oth)))} if r.random()<.5 else {}
        if k=='ASSOCIATION' or (k=='MARGINAL' and r.random()<.7): q['given']=giv if k!='MARGINAL' or r.random()<.5 else {**giv,'X':r.randrange(2)}
        if k in('NDE','NIE'):
            if not oth: continue
            q['mediators']=r.sample(oth,r.randint(1,min(3,len(oth))))
        t=truth(m,j,q)
        if t is None: continue
        q['comparison']=r.choice(['LT','GT','LE','GE','EQ']) ; q['threshold']=max(-1,min(1,r.choice([0,.5 if k=='MARGINAL' else 0,t+r.uniform(-.03,.03)])))
        json.dump({'id':i,'kind':k,'truth':t,'form':{'variables':vs,'arrows':[[a,b] for b in vs for a in pa[b]],'hidden':sorted(hid),'probabilities':fs,'query':q}},fo); fo.write('\n'); i+=1

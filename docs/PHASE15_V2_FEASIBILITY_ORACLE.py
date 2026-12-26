# Independent synthetic oracle against SciPy HiGHS (BSD-3-Clause), version 1.17.0.
# No CLadder data, no calls to AI models.
import json,itertools,random,numpy as np
from scipy.optimize import linprog
r=random.Random(20261226)
names=['A','B','C','D']
cells=[dict(zip(names,v)) for v in itertools.product((0,1),repeat=len(names))]
def mask(event):
    return np.array([float(all(c[k]==v for k,v in event.items())) for c in cells])
def one(case):
    w=np.array([r.randint(1,40) for _ in cells],dtype=float);w/=w.sum()
    facts=[]
    keys=set()
    while len(facts)<12:
        choices=r.sample(names,r.randint(1,3));ev={choices[0]:r.randrange(2)}
        giv={k:r.randrange(2) for k in choices[1:]}
        key=json.dumps([ev,giv],sort_keys=True)
        if key in keys: continue
        keys.add(key)
        p=float(mask(ev|giv)@w/(mask(giv)@w))
        if case%3==0: p=round(p,2);radius=.005
        else: radius=0
        if case%2 and len(facts)>7: p=r.choice([.05,.95])
        facts.append(dict(event=ev,given=giv,p=p,radius=radius))
    A=[]
    for f in facts:
        n=mask(f['event']|f['given']);d=mask(f['given'])
        A.extend([n-min(1,f['p']+f['radius'])*d,max(0,f['p']-f['radius'])*d-n])
    res=linprog(np.zeros(len(cells)),A_ub=np.array(A),b_ub=np.zeros(len(A)),A_eq=[np.ones(len(cells))],b_eq=[1],bounds=(0,None),method='highs')
    assert res.status in (0,2),res.message
    return {'case':case,'feasible':bool(res.success),'facts':facts}
rows=[one(i) for i in range(48)]
print('HiGHS expected',sum(x['feasible'] for x in rows),'feasible,',sum(not x['feasible'] for x in rows),'infeasible')
open('app/src/test/resources/metacog/v2_feasibility_reference.jsonl','w').write('\n'.join(json.dumps(x,separators=(',',':')) for x in rows)+'\n')

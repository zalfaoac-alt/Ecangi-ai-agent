import json,sys,collections
T=collections.defaultdict(collections.Counter);bad=[]
for a,b in zip(open(sys.argv[1]),open(sys.argv[2])):
    c=json.loads(a);o=json.loads(b);x=o.get('answer','REFUSED');t=c['truth'];k=c['kind']
    if 'error' in o:s='ERROR'
    elif k in('IMPOSSIBLE','POSSIBLE','EDGE'): s='answered' if x is not None and x!='REFUSED' else 'none'
    else: s='right' if x==t else 'unknown' if x is None else 'WRONG' if x!='REFUSED' else 'refused'
    T[k][s]+=1
    if s in('WRONG','ERROR') or (k=='IMPOSSIBLE' and s=='answered'): bad.append((c,o))
for k in T:print(k,dict(T[k]))
for c,o in sorted(bad,key=lambda z:len(json.dumps(z[0])))[:3]:print(json.dumps(c),o)

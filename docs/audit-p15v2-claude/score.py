import json,sys,collections
T=collections.defaultdict(collections.Counter);w=[]
for a,b in zip(open(sys.argv[1]),open(sys.argv[2])):
    c=json.loads(a);o=json.loads(b);x=o.get('answer') if o['parsed'] else None
    s='right' if x==c['truth'] else 'unknown' if x is None else 'wrong'
    for k in(('ALL',),(c['kind'],),(c['kind'],c['graph'])):T[k][s]+=1
    if not o['parsed'] or 'error' in o:T[('refused form or error',)][c['kind']]+=1
    if s=='wrong':w.append((c,o))
for k in sorted(T):print(' / '.join(k),T[k]['right'],T[k]['unknown'],T[k]['wrong']) if 'ref' not in k[0] else print(k,T[k])
n=sum(T[('ALL',)].values());print('answered',round(100*(1-T[('ALL',)]['unknown']/n),1),'%')
for c,o in w:print('WRONG',json.dumps(c),o)

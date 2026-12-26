import json,sys,collections
C=collections.Counter; tot=C();ans=C();bad=[];wrong=[];err=[];ref=C();ms=[]
for a,b in zip(open(sys.argv[1]),open(sys.argv[2])):
    c=json.loads(a);o=json.loads(b);k=c['kind'];tot[k]+=1;ms.append(o['ms'])
    if 'error' in o: err.append((c,o))
    if not o['parsed']: ref[k]+=1
    if 'low' in o:
        ans[k]+=1
        if not o['low']-1e-7<=c['truth']<=o['high']+1e-7: bad.append((c,o))
    if o.get('answer'):
        d=c['truth']-c['form']['query']['threshold']; t={'LT':d<0,'GT':d>0,'EQ':abs(d)<1e-7,'LE':d<=1e-7,'GE':d>=-1e-7}[c['form']['query']['comparison']]
        if abs(d)>1e-7 and (o['answer']=='yes')!=t: wrong.append((c,o))
print('cases',dict(tot));print('bounded',dict(ans));print('refused form',dict(ref));print('OUTSIDE BOUNDS',len(bad),C(c['kind'] for c,_ in bad),'WRONG',len(wrong),C(c['kind'] for c,_ in wrong),'errors',len(err),'max ms',max(ms))
for c,o in sorted(bad+wrong+err,key=lambda z:len(json.dumps(z[0])))[:3]: print(json.dumps(c),'\n  ->',o)

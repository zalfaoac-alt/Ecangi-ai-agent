# my own typing of CLadder questions. usage: type.py used|unused OUT [SHA]   (unused mode is for the frozen SHA only)
import json,re,sys,collections,hashlib
mode,outp=sys.argv[1:3]
T='/home/user/ecangi-ai-agent/app/src/test/resources/metacog/cladder_models.txt'
q=json.load(open('cladder/data/cladder-v1-questions.json'));mm={x['model_id']:x for x in json.load(open('cladder/data/cladder-v1-meta-models.json'))}
ids={int(l.split('|')[0]) for l in open(T) if l[0]!='#'}
live={int(json.loads(l)['id'].split('-')[1]) for l in open('work/live.jsonl') if 'cladder' in l}
ids|={x['meta']['model_id'] for x in q if x['question_id'] in live}
print('used models',len(ids),'live',len(live))
if mode=='used': q=[x for x in q if x['meta']['model_id'] in ids]
else:
    sha=sys.argv[3];assert len(sha)==40
    q=[x for x in q if x['meta']['model_id'] not in ids];by=collections.defaultdict(list)
    for x in q: by[x['meta']['query_type']].append(x)
    q=[]
    for t in sorted(by):
        s=sorted(by[t],key=lambda x:hashlib.sha256(f"{sha}:{x['question_id']}".encode()).hexdigest());q+=s[:60]
        print(t,'available',len(s),'taken',min(60,len(s)))
def leaves(t): return [z for s in t for z in leaves(s)] if isinstance(t,list) else [t]
def facts(g,text):
    out=[]
    for k,v in g.items():
        m=re.fullmatch(r'[pP]\((.*?)(?:\|(.*))?\)',k.replace(' ',''));ev={}
        for e in m[1].split(','): n,_,b=e.partition('=');ev[n]=int(b or 1)
        ps=m[2].split(',') if m[2] else [];L=leaves(v);assert len(L)==2**len(ps),k
        for i,p in enumerate(L): out.append({'event':ev,'given':{n:i>>(len(ps)-1-j)&1 for j,n in enumerate(ps)},'p':p})
    # the rounded number must be the one a reader sees in the question
    shown=[int(z) for z in re.findall(r'is (\d+)%',text)]
    if collections.Counter(shown)!=collections.Counter(int(f'{100*f["p"]:.0f}') for f in out): raise ValueError('shown numbers differ')
    for f in out: f['p']=int(f'{100*f["p"]:.0f}')/100;f['radius']=.005
    return out
res=[];skip=[]
for x in q:
    m=x['meta'];b=mm[m['model_id']];t=m['query_type'];ar=[a.split('->') for a in b['structure'].replace(' ','').split(',')]
    vs=sorted({v for a in ar for v in a});g=x['question'].lower();S=x['given_info']
    hid=[v for v in vs if re.search(re.escape(b['variable_mapping'].get(v+'name','?'))+r' is unobserved',b['background'],re.I)]
    g=re.sub(r'\bor (higher|lower)\b','',g);X=m.get('treatment','X');Y=m.get('outcome','Y')
    # direction from the words of the question
    up=re.search(r'\b(increase|more likely|larger|greater|higher|positively)\b',g);dn=re.search(r'\b(decrease|less likely|smaller|lower|negatively)\b',g)
    try:
        note=''
        if t in('ate','ett','nde','nie','correlation','exp_away','marginal'):
            assert bool(up)!=bool(dn),'direction';d=1 if up else -1
            if (d>0)!=m['polarity']: note='polarity differs from words'
            P=facts(m['given_info'],S)
        if t=='marginal': Q={'kind':'MARGINAL','outcome':Y,'comparison':'GT' if d>0 else 'LT','threshold':.5}
        elif t in('ate','correlation','exp_away','nde','nie','ett'):
            if t=='ett': d=-d # asked about the untreated world: more likely if NOT treated = negative effect
            Q={'kind':{'correlation':'ASSOCIATION','exp_away':'ASSOCIATION'}.get(t,t.upper()),'cause':X,'outcome':Y,'comparison':'GT' if d>0 else 'LT','threshold':0}
            if t=='correlation':Q['given']={}
            if t=='exp_away':Q['given']={m['collider']:1}
            if t in('nde','nie'):Q['mediators']=m['mediators']
        elif t=='backadj':
            w=re.search(r'method ([12]) than method ([12])',g);a=m['given_info'];i=int(w[1])-1;assert int(w[2])==2-i;P=[]
            for j in(0,1):
                part=S.split('Method 1:')[1].split('Method 2:')[j];assert ('case by case' in part)==bool(a[j]),'method text'
            Q={'kind':'BACKDOOR','cause':X,'outcome':Y,'adjust':a[i],'alternative':a[1-i],'comparison':'GT','threshold':0}
        elif t=='collider_bias':
            neg='does not affect' in g;P=[];Q={'kind':'CAUSAL_PATH','cause':X,'outcome':Y,'comparison':'EQ' if neg else 'GT','threshold':0}
        elif t=='det-counterfactual':
            P=[];rule={}
            for l in x['reasoning']['step4'].split('\n'):
                n,r=[z.strip() for z in l.split(' = ',1)]
                if r in'01': continue
                rule[n]=r
            for n,r in list(rule.items()):
                pa={a for a,c in ar if c==n}
                for _ in rule: # the reference may name an equal sibling instead of the parent
                    r=re.sub(r'[A-Z]\d*',lambda z:z[0] if z[0] in pa or z[0] not in rule else '('+rule[z[0]]+')',r)
                pa=sorted({a for a,c in ar if c==n});assert set(re.findall(r'[A-Z]\d*',r))==set(pa) and re.fullmatch(r'[XYV\d\s()]|(?:[XYV]\d*|and|or|not|[\s()\[\]=01])+',r),'rule '+r
                for i in range(2**len(pa)):
                    v={p:i>>j&1 for j,p in enumerate(pa)};P.append({'event':{n:1},'given':v,'p':int(bool(eval(r,{'__builtins__':{}},v))),'radius':0})
            Q={'kind':'COUNTERFACTUAL','cause':X,'outcome':Y,'given':m['given_info'],'intervention':m['action'],'comparison':'EQ','threshold':int(m['polarity'])}
        else: raise ValueError('kind '+t)
        res.append({'id':x['question_id'],'kind':t,'graph':m['graph_id'],'truth':x['answer'],'note':note,'form':{'variables':vs,'arrows':ar,'hidden':hid,'probabilities':P,'query':Q}})
    except Exception as e: skip.append((t,x['question_id'],repr(e)[:80]))
open(outp,'w').write('\n'.join(json.dumps(r) for r in res)+'\n')
print('typed',len(res),'not typed',len(skip),skip[:12],'notes',collections.Counter((r['kind'],r['note']) for r in res if r['note']))
print('hidden by graph',collections.Counter((r['graph'],tuple(r['form']['hidden'])) for r in res))

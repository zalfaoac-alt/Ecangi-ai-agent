import json,random,base64,sys
r=random.Random(5);forms=[json.loads(l)['form'] for l in open('work/used.jsonl')]+[json.loads(l)['form'] for l in open('work/c1.jsonl')][:1500]
TOK=['{','}','[',']',',',':','"','\\','\\u0070','"p":0.2,','null','true','01','1.','.5','-','+1','1e5','NaN','/**/','//x\n','#',"'",' ','\t','\n','\x0b','\u00a0','=',';','{"a":{"a":{}}}','[[[]]]','"event":{},','"query":{},']
class Bad(Exception):pass
def hook(ps):
    if len({k for k,_ in ps})!=len(ps): raise Bad
    return dict(ps)
def nan(_): raise Bad
def depth(s):
    d=m=0;q=e=False
    for c in s:
        if q:
            if e:e=False
            elif c=='\\':e=True
            elif c=='"':q=False
        elif c=='"':q=True
        elif c in'{[':d+=1;m=max(m,d)
        elif c in'}]':d-=1
    return m
def esckey(s): # a key containing a backslash
    import re
    return re.search(r'"(?:[^"\\]|\\.)*\\.(?:[^"\\]|\\.)*"[ \t\r\n]*:',s) is not None
def ok(s):
    try: v=json.loads(s,object_pairs_hook=hook,parse_constant=nan)
    except(ValueError,Bad,RecursionError): return False
    return isinstance(v,dict) and depth(s)<=4 and not esckey(s)
a=open('work/fz.in','w');b=open('work/fz.exp','w')
for i in range(60000):
    s=json.dumps(r.choice(forms),separators=r.choice([(',',':'),(', ',': ')]),indent=r.choice([None,None,1]))
    for _ in range(r.choice([0,1,1,1,2,3])):
        p=r.randrange(len(s)+1);k=r.randrange(3)
        s=s[:p]+r.choice(TOK)+s[p:] if k==0 else s[:p]+s[p+r.randint(1,4):] if k==1 else s[:p]+r.choice(TOK)+s[p+1:]
    if s and (s[0]!='{' or s[-1]!='}'): s='{'+s[1:-1]+'}'
    a.write(base64.b64encode(s.encode()).decode()+'\n');b.write(f'{ok(s)}\n'.lower())

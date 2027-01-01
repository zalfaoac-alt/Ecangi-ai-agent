# Plants each fault of mutants.json alone, runs the tests around it, then, if none noticed, the whole JVM suite.
import json,subprocess,sys,glob,re,os
import xml.etree.ElementTree as X
part,parts=int(sys.argv[1]),int(sys.argv[2])
NEAR=['*progress*','*library*','*Library*','*watch*','*deepmemory*','*composio*','*AppDirectory*','*TopicsDialog*','*PreferencesCard*','*iaaa.cite*','*iaaa.mind*','*WorkLog*']
def run(tests):
    subprocess.run('rm -rf app/build/test-results',shell=True)
    cmd=['gradle','--continue',':app:testDebugUnitTest']+[a for t in tests for a in('--tests',t)]
    p=subprocess.run(cmd,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,text=True)
    bad=[];n=0
    for f in glob.glob('app/build/test-results/testDebugUnitTest/*.xml'):
        for c in X.parse(f).getroot().iter('testcase'):
            n+=1
            if c.find('failure') is not None or c.find('error') is not None: bad.append(c.get('classname').split('.')[-1]+'.'+c.get('name'))
    return p.returncode,n,bad,p.stdout
def say(**k): print('MUTANT '+json.dumps(k,ensure_ascii=False),flush=True)
c,n,bad,o=run(NEAR); say(id='BASE',tests=n,failed=bad,code=c)
if c: print(o[-3000:]); sys.exit(1)
for i,m in enumerate(json.load(open('mutants.json'))):
    if i%parts!=part: continue
    s=open(m['file'],encoding='utf8').read(); assert s.count(m['old'])==1
    open(m['file'],'w',encoding='utf8').write(s.replace(m['old'],m['new']))
    c,n,bad,o=run(NEAR); scope='near'
    if c==0: c,n,bad,o=run([]); scope='all'
    err=re.findall(r'^e: .*',o,re.M)[:2]
    say(id=m['id'],result='not compiled' if err else 'caught' if bad else 'survived' if c==0 else 'run failed',scope=scope,tests=n,by=bad[:6],count=len(bad),err=err)
    open(m['file'],'w',encoding='utf8').write(s)

# Plants each fault of mutants.json alone, runs the tests around it, then, if none noticed, the whole JVM suite.
import json,subprocess,sys,glob,re,os
import xml.etree.ElementTree as X
only=sys.argv[1].split(',')
NEAR=['*progress*','*library*','*Library*','*watch*','*deepmemory*','*composio*','*AppDirectory*','*TopicsDialog*','*PreferencesCard*','*iaaa.cite*','*iaaa.mind*','*WorkLog*']
def run(tests):
    subprocess.run('rm -rf app/build/test-results',shell=True)
    cmd=['gradle','--continue',':app:testDebugUnitTest']+[a for t in tests for a in('--tests',t)]
    log=open('/tmp/run.txt','w'); p=subprocess.Popen(cmd,stdout=log,stderr=subprocess.STDOUT,start_new_session=True)
    try: code=p.wait(timeout=900 if tests else 1800)
    except subprocess.TimeoutExpired:
        import signal; os.killpg(p.pid,signal.SIGKILL); subprocess.run('pkill -9 -f "Gradle Test Executor"; gradle --stop',shell=True); return -9,0,[],''
    out=open('/tmp/run.txt').read()
    bad=[];n=0
    for f in glob.glob('app/build/test-results/testDebugUnitTest/*.xml'):
        for c in X.parse(f).getroot().iter('testcase'):
            n+=1
            if c.find('failure') is not None or c.find('error') is not None: bad.append(c.get('classname').split('.')[-1]+'.'+c.get('name'))
    return code,n,bad,out
def say(**k): print('MUTANT '+json.dumps(k,ensure_ascii=False),flush=True)
c,n,bad,o=run(NEAR); say(id='BASE',tests=n,failed=bad,code=c)
if c: print(o[-3000:]); sys.exit(1)
for i,m in enumerate(json.load(open('mutants.json'))):
    if m['id'] not in only: continue
    s=open(m['file'],encoding='utf8').read(); assert s.count(m['old'])==1
    open(m['file'],'w',encoding='utf8').write(s.replace(m['old'],m['new']))
    c,n,bad,o=run(NEAR); scope='near'
    if c==0: c,n,bad,o=run([]); scope='all'
    err=re.findall(r'^e: .*',o,re.M)[:2]
    say(id=m['id'],result='not compiled' if err else 'caught' if bad else 'survived' if c==0 else 'the tests never ended' if c==-9 else 'run failed',scope=scope,tests=n,by=bad[:6],count=len(bad),err=err)
    open(m['file'],'w',encoding='utf8').write(s)

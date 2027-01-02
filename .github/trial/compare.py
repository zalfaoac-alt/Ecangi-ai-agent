import sys; sys.dont_write_bytecode=True; sys.path.insert(0,'.github/scripts')
import json, quality_ratchet as q
from pathlib import Path as P
b=json.load(open('.github/quality/ratchet-baseline.json'))
a=q.read_reports(P('app/build/reports/detekt/detekt.xml'),P('app/build/reports/kover/reportDebug.xml'))
for m,(c,t) in a['coverage'][':app'].items(): print(m,c,t,round(100*c/t,2),'base',b['coverage'][':app'][m],round(100*b['coverage'][':app'][m][0]/b['coverage'][':app'][m][1],2))
print(sum(a['detekt'].values()),sum(b['detekt'].values()))
print('\n'.join(q.compare(b,a)))
up = [(r, n, b['detekt'].get(r, 0)) for r, n in sorted(a['detekt'].items()) if n > b['detekt'].get(r, 0)]
print('DETEKT FINDINGS', sum(a['detekt'].values()), 'FLOOR', sum(b['detekt'].values()), 'ABOVE THEIR FLOOR:', up or 'none')

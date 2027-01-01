import sys; from tokenizers import Tokenizer
t=Tokenizer.from_file(sys.argv[1]+'/tokenizer.json'); out=[]
texts=[c for l in open('app/src/test/resources/meaning/pairs.tsv') if not l.startswith('#') for c in l.rstrip('\n').split('\t') if c!='-']
texts+=['task: search result | query: كم راتبي؟','title: none | text: Café à 3,5 € — déjà vu','x','العربيّة المُشَكَّلة','😀👨‍👩‍👧 emoji','http://a.b/c?d=1&e=2','CamelCase snake_case 1234567890','漢字かな交じり文','٣٤٥ ليرة','a<b>c</b> [x](y)','user\u200fبعد علامة','ﷺ ½ ²']
for x in texts:
    e=t.encode(x); out.append(' '.join(str(i) for i,m in zip(e.ids,e.attention_mask) if m)+'\t'+x)
open(sys.argv[1]+'/ids.tsv','w').write('\n'.join(out)+'\n')

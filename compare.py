import hashlib, os, time, traceback
import numpy as np, onnxruntime as ort
from huggingface_hub import hf_hub_download, HfApi
from tokenizers import Tokenizer
rows=[l.rstrip('\n').split('\t') for l in open('pairs.tsv') if not l.startswith('#')]
mem=[a for a,_ in rows if a!='-']; ask=[(q,i) for i,(a,q) in enumerate(rows) if a!='-']; none=[q for a,q in rows if a=='-']
C=[('Xenova/multilingual-e5-small',['onnx/model_quantized.onnx'],'query: ','passage: ','mean'),
   ('Xenova/paraphrase-multilingual-MiniLM-L12-v2',['onnx/model_quantized.onnx'],'','','mean'),
   ('onnx-community/embeddinggemma-300m-ONNX',['onnx/model_q4.onnx','onnx/model_q4.onnx_data'],'task: search result | query: ','title: none | text: ','out'),
   ('onnx-community/embeddinggemma-300m-ONNX',['onnx/model_quantized.onnx','onnx/model_quantized.onnx_data'],'task: search result | query: ','title: none | text: ','out'),
   ('Xenova/multilingual-e5-base',['onnx/model_quantized.onnx'],'query: ','passage: ','mean')]
for repo,files,qp,pp,how in C:
    try:
        info=HfApi().model_info(repo,files_metadata=True)
        print('\n==',repo,files[0],'rev',info.sha,'gated',info.gated,'licence',(info.card_data or {}).get('license') if info.card_data else None)
        for s in info.siblings:
            if s.rfilename in files or s.rfilename in('tokenizer.json','sentencepiece.bpe.model','tokenizer.model'): print('  ',s.rfilename,s.size,s.lfs.sha256 if s.lfs else None)
        paths=[hf_hub_download(repo,f) for f in files]; tok=Tokenizer.from_file(hf_hub_download(repo,'tokenizer.json'));
        o=ort.SessionOptions(); o.intra_op_num_threads=2
        s=ort.InferenceSession(paths[0],o); names=[i.name for i in s.get_inputs()]; outs=[x.name for x in s.get_outputs()]; print('  in',names,'out',outs)
        def emb(t):
            e=tok.encode(t); ids=np.array([[i for i,m in zip(e.ids,e.attention_mask) if m]],dtype=np.int64); f={'input_ids':ids,'attention_mask':np.ones_like(ids),'token_type_ids':np.zeros_like(ids)}
            r=dict(zip(outs,s.run(None,{k:v for k,v in f.items() if k in names})))
            v=r['sentence_embedding'][0] if 'sentence_embedding' in r else list(r.values())[0][0].mean(0)
            return v/np.linalg.norm(v)
        t=time.time(); M=np.stack([emb(pp+x) for x in mem]); Q=np.stack([emb(qp+q) for q,_ in ask]); N=np.stack([emb(qp+q) for q in none]); dt=(time.time()-t)/(len(mem)+len(ask)+len(none))
        S=Q@M.T; rank=[int((S[i]>S[i,j]).sum()) for i,(_,j) in enumerate(ask)]
        print('  ms each %.0f'%(dt*1000),'first %d/%d'%(sum(r==0 for r in rank),len(rank)),'in3',sum(r<3 for r in rank),'in5',sum(r<5 for r in rank))
        good=sorted(S[i,j] for i,(_,j) in enumerate(ask)); bad=sorted((N@M.T).max(1))
        print('  right pair scores min/10%%/median %.3f %.3f %.3f'%(good[0],good[4],good[20]),'| best score of unanswerable: %s'%['%.3f'%b for b in bad])
        z=(S-S.mean(1,keepdims=True))/S.std(1,keepdims=True); zn=(N@M.T); zn=((zn-zn.mean(1,keepdims=True))/zn.std(1,keepdims=True)).max(1)
        print('  z right median %.2f'%np.median([z[i,j] for i,(_,j) in enumerate(ask)]),'z none',['%.2f'%x for x in zn])
        for i,(q,j) in enumerate(ask):
            if rank[i]>=3: print('   missed',rank[i],q,'->',mem[int(S[i].argmax())])
    except Exception: traceback.print_exc()

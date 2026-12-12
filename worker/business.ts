import {checkSnapshot, matchToken, open, seal, verifyHex} from './crypto.ts';
import {count, incoming, numberId, object, parseSnapshot, quote, reject, Rejected, safeId, tenantId, text} from './protocol.ts';
import type {Incoming, Snapshot} from './protocol.ts';

export interface Store {
  read(tenant: string): Promise<{version:number;sealed:string} | undefined>;
  compareAndSet(tenant: string, expectedVersion: number, sealed: string): Promise<boolean>;
}
type Category = 'SNAPSHOT_PRICE'|'UNGROUNDED_PRICE'|'OWNER_REVIEW'|'NO_SNAPSHOT'|'BUDGET_PAUSED'|
  'OWNER_APPROVED'|'OWNER_EDITED'|'OWNER_DECLINED';
type Status = 'ESCALATED'|'OUTCOME_UNKNOWN'|'ACCEPTED_BY_TRANSPORT'|'DECLINED';
type Receipt = {incomingId:string;outgoingId:string|null;status:Status;category:Category;costMinor:number|null;currency:string|null};
type Entry = {incoming:Incoming; receipt:Receipt; outgoingText?:string};
type State = {seq:number;snapshot?:Snapshot;snapshotSignature?:string;entries:Entry[]};
type Send = {phoneNumberId:string;recipient:string;text:string;incomingId:string};
type Sent = {status:'accepted';id:string;costMinor?:number;currency?:string};
type Config = {
  metaKey:Uint8Array; verifyToken:string; mapping:ReadonlyMap<string,string>;
  keys:ReadonlyMap<string,Uint8Array>; store:Store; send:(request:Send)=>Promise<Sent>;
};
type SyncOutput = {receipt?:Receipt;send?:Send;payload?:unknown};

const bodyLimit = 512 * 1024, maxEntries=512;
async function readBody(request: Request): Promise<Uint8Array<ArrayBuffer>> {
  if (Number(request.headers.get('Content-Length')) > bodyLimit) return reject(413);
  const chunks:Uint8Array[]=[];
  let size=0;
  const reader=request.body?.getReader();
  if (reader) try {
    for (;;) {
      const next=await reader.read();
      if (next.done) break;
      size+=next.value.length;
      if (size>bodyLimit) {await reader.cancel(); return reject(413);}
      chunks.push(next.value);
    }
  } finally {reader.releaseLock();}
  const bytes=new Uint8Array(size);
  let offset=0;
  for (const c of chunks) {bytes.set(c,offset);offset+=c.length;}
  return bytes;
}
const respond = (body:string,status=200,media='text/plain') =>
  new Response(body,{status,headers:{'content-type':media,'cache-control':'no-store'}});
const receipt=(id:string,status:Status,category:Category):Receipt =>
  ({incomingId:id,outgoingId:null,status,category,costMinor:null,currency:null});
const transactionReceipt=(m:Incoming, outgoingText:string):Send =>
  ({phoneNumberId:m.number,recipient:m.sender,incomingId:m.id,text:outgoingText});

function synced(state: State) {
  const threads=new Map<string,{phoneNumberId:string;customer:string;messages:unknown[]}>();
  for (const e of state.entries) {
    const key=e.incoming.number+':'+e.incoming.sender;
    if (!threads.has(key)) threads.set(key,{phoneNumberId:e.incoming.number,customer:e.incoming.sender,messages:[]});
    threads.get(key)!.messages.push({
      id:e.incoming.id,customerText:e.incoming.body ?? null,outgoingText:e.outgoingText ?? null,status:e.receipt.status,
    });
  }
  return {
    snapshotRevision:state.snapshot?.revision ?? null, threads:[...threads.values()],
    escalations:state.entries.filter(e=>e.receipt.status==='ESCALATED').map(e=>({id:e.incoming.id,category:e.receipt.category})),
    receipts:state.entries.map(e=>e.receipt),
    costs:state.entries.map(e=>e.receipt).filter(r=>r.costMinor!==null),
  };
}

export function createWorker(config:Config) {
  const keys=new Map([...config.keys].map(([id,key])=>[id,new Uint8Array(key)]));
  const meta=new Uint8Array(config.metaKey), verifyToken=config.verifyToken;
  const mapping=new Map(config.mapping);
  if (meta.length<32 || !text(verifyToken,512) || !mapping.size || !keys.size ||
    [...keys].some(([id,key])=>!tenantId(id) || key.length!==32) ||
    new Set([...keys.values()].map(k=>k.join(','))).size!==keys.size ||
    [...mapping].some(([n,id])=>!numberId(n) || !keys.has(id))) throw new Error('Invalid gateway configuration');

  async function tx<T>(tenant:string, action:(s:State)=>T):Promise<T> {
    const key=keys.get(tenant)!;
    for (let n=0;n<12;n++) {
      const cell=await config.store.read(tenant);
      const state=cell ? await open(key,tenant,'database',cell.sealed) as State : {seq:0,entries:[]};
      const result=action(state);
      const next=await seal(key,tenant,'database',state);
      if (await config.store.compareAndSet(tenant,cell?.version ?? 0,next)) return result;
    }
    return reject(503);
  }
  async function deliver(tenant:string, request:Send, initial:Receipt):Promise<Receipt> {
    // The reservation is durably OUTCOME_UNKNOWN before transport. No retry after exceptions or crashes.
    const allowed=await tx(tenant,s=>{
      const e=s.entries.find(x=>x.incoming.id===request.incomingId);
      if (!e || e.receipt.status!=='OUTCOME_UNKNOWN') return false;
      if (s.snapshot?.paused!==false) {
        e.receipt=receipt(request.incomingId,'ESCALATED','BUDGET_PAUSED'); delete e.outgoingText;
        return false;
      }
      return true;
    });
    if (!allowed) return receipt(request.incomingId,'ESCALATED','BUDGET_PAUSED');
    let receiptFromTransport:Receipt;
    try {
      const reply=await config.send(request);
      if (reply?.status!=='accepted' || !safeId(reply.id)) return initial;
      const cost=count(reply.costMinor) && typeof reply.currency==='string' && /^[A-Z]{3}$/.test(reply.currency);
      receiptFromTransport={...initial,outgoingId:reply.id,status:'ACCEPTED_BY_TRANSPORT',
        costMinor:cost ? reply.costMinor! : null,currency:cost ? reply.currency! : null};
    } catch {return initial;}
    return tx(tenant,s=>{
      const e=s.entries.find(x=>x.incoming.id===request.incomingId);
      if (!e || e.receipt.status!=='OUTCOME_UNKNOWN') return reject(503);
      e.receipt=receiptFromTransport;
      return receiptFromTransport;
    });
  }
  async function intercept(message:Incoming) {
    const plan=await tx(message.tenant,s=>{
      if (s.entries.some(x=>x.incoming.id===message.id)) return null;
      if (s.entries.length>=maxEntries) return reject(503);
      const p=s.snapshot?.priceReplies && s.snapshot.products.find(x=>x.sku===message.sku);
      const category=s.snapshot?.paused ? 'BUDGET_PAUSED' : !s.snapshot ? 'NO_SNAPSHOT' :
        p ? 'SNAPSHOT_PRICE' : message.sku ? 'UNGROUNDED_PRICE' : 'OWNER_REVIEW';
      const auto=category==='SNAPSHOT_PRICE' && p;
      const r=receipt(message.id,auto ? 'OUTCOME_UNKNOWN':'ESCALATED',category);
      const outgoingText=auto ? quote(auto) : undefined;
      s.entries.push({incoming:message,receipt:r,outgoingText});
      return outgoingText ? {send:transactionReceipt(message,outgoingText),receipt:r} : null;
    });
    if (plan) await deliver(message.tenant,plan.send,plan.receipt);
  }

  async function sync(request:Request, tenant:string) {
    const key=keys.get(tenant);
    if (!key) return reject(401);
    const raw=await readBody(request);
    let json:unknown;
    try {json=await open(key,tenant,'request',new TextDecoder('utf-8',{fatal:true}).decode(raw));}
    catch {return reject(401);}
    const op=object(json);
    const seq=op.seq;
    if (!count(seq) || seq===0) return reject(400);
    let snapshot:Snapshot|undefined;
    if (op.kind==='snapshot') {
      snapshot=parseSnapshot(op.snapshot);
      if (!await checkSnapshot(key,tenant,op.snapshot,op.signature)) return reject(400);
    }
    const action=await tx<SyncOutput>(tenant,s=>{
      if (seq<=s.seq) return reject(409);
      s.seq=seq;
      if (snapshot) {
        if (snapshot.revision<=(s.snapshot?.revision ?? 0)) return reject(409);
        s.snapshot=snapshot; s.snapshotSignature=op.signature; return {payload:{snapshotRevision:snapshot.revision}};
      }
      if (op.kind==='pull') return {payload:synced(s)};
      if (op.kind!=='review' || !safeId(op.id) || !['approve','edit','decline'].includes(op.decision)) return reject(400);
      const entry=s.entries.find(x=>x.incoming.id===op.id);
      if (!entry) return reject(404);
      if (entry.receipt.status!=='ESCALATED') return reject(409);
      if (op.decision==='decline') {
        entry.receipt=receipt(op.id,'DECLINED','OWNER_DECLINED'); return {receipt:entry.receipt};
      }
      if (s.snapshot?.paused!==false) return reject(409);
      if (!text(op.text,4096)) return reject(400);
      entry.outgoingText=op.text;
      entry.receipt=receipt(op.id,'OUTCOME_UNKNOWN',op.decision==='edit'?'OWNER_EDITED':'OWNER_APPROVED');
      return {receipt:entry.receipt,send:transactionReceipt(entry.incoming,op.text)};
    });
    const result=action.send ? {receipt:await deliver(tenant,action.send,action.receipt!)} :
      action.payload ?? {receipt:action.receipt};
    return respond(await seal(key,tenant,'response',result),200,'application/json');
  }

  return {async fetch(request:Request):Promise<Response> {
    const url=new URL(request.url);
    try {
      if (url.pathname==='/webhook' && request.method==='GET') {
        const token=url.searchParams.get('hub.verify_token'), challenge=url.searchParams.get('hub.challenge');
        if (url.searchParams.get('hub.mode')!=='subscribe' || !text(token,512) ||
          !challenge?.match(/^[0-9]{1,100}$/) || !await matchToken(meta,verifyToken,token)) return reject(403);
        return respond(challenge);
      }
      if (url.pathname==='/webhook' && request.method==='POST') {
        const signature=/^sha256=([0-9a-f]{64})$/.exec(request.headers.get('x-hub-signature-256') ?? '')?.[1];
        if (!signature) return reject(401);
        const bytes=await readBody(request);
        if (!await verifyHex(meta,bytes,signature)) return reject(401);
        let payload:unknown;
        try {payload=JSON.parse(new TextDecoder('utf-8',{fatal:true}).decode(bytes));}
        catch {return reject(400);}
        for (const message of incoming(payload,mapping)) await intercept(message);
        return respond('OK');
      }
      const tenant=/^\/sync\/([A-Za-z0-9_-]{1,64})$/.exec(url.pathname)?.[1];
      if (tenant && request.method==='POST') return await sync(request,tenant);
      return respond('Not found',404);
    } catch (error) {
      return respond('Request rejected',error instanceof Rejected ? error.status : 503);
    }
  }};
}

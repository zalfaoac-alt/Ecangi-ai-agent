import test from 'node:test';
import assert from 'node:assert/strict';
import {createWorker} from './business.ts';
import {seal, open, signHex, signSnapshot} from './crypto.ts';
const keyA = new Uint8Array(32).fill(10), keyB = new Uint8Array(32).fill(20), meta = new Uint8Array(32).fill(30);
const encode = (s: string) => new TextEncoder().encode(s);
function fixture() {
  const cells = new Map(), messages = [];
  let failSend = false;
  const port = {
    read: async (id: string) => cells.get(id),
    compareAndSet: async (id: string, expected: number, sealed: string) => {
      if ((cells.get(id)?.version ?? 0) !== expected) return false;
      cells.set(id, {version: expected + 1, sealed}); return true;
    },
  };
  const worker = createWorker({metaKey: meta, verifyToken: 'synthetic-verify-token',
    mapping: new Map([['101', 'alpha'], ['102', 'alpha'], ['201', 'beta']]),
    keys: new Map([['alpha', keyA], ['beta', keyB]]), store: port,
    send: async (body) => {
      messages.push(body);
      if (failSend) throw new Error('synthetic transport timeout');
      return {id: 'out-' + messages.length, status: 'accepted'};
    },
  });
  const webhook = async (id: string, number: string, asked: {text?: string; sku?: string; category?: string}, bad = false) => {
    const bits = asked.sku
      ? {type: 'interactive', interactive: {type: 'button_reply', button_reply: {id: 'price:' + asked.sku}}}
      : {type: 'text', text: {body: asked.text}};
    const body = JSON.stringify({object:'whatsapp_business_account', entry:[{changes:[{field:'messages', value:{
      messaging_product:'whatsapp', metadata:{phone_number_id:number}, messages:[{id,from:'999',...bits}]
    }}]}]});
    const signature = bad ? '00'.repeat(32) : await signHex(meta, encode(body));
    return worker.fetch(new Request('https://test.invalid/webhook', {method:'POST', body,
      headers:{'X-Hub-Signature-256':'sha256=' + signature}}));
  };
  let sequence = 0;
  const sync = async (id: string, op: object, key = id === 'alpha' ? keyA : keyB) => {
    const wire = await seal(key, id, 'request', {...op, seq: ++sequence});
    const r = await worker.fetch(new Request('https://test.invalid/sync/'+id, {method:'POST',body:wire}));
    return r.ok ? await open(key, id, 'response', await r.text()) : {http: r.status};
  };
  const push = async (id: string, snapshot: object) => {
    const key = id === 'alpha' ? keyA : keyB;
    return sync(id, {kind:'snapshot', snapshot, signature:await signSnapshot(key, id, snapshot)});
  };
  const snapshot = (currency = 'USD', minor = 1250, paused = false, revision = 1) =>
    ({revision, paused, priceReplies:true, products:[{sku:'milk', label:'Milk', currency, minor}]});
  return {worker, webhook, sync, push, snapshot, cells, messages, fail: () => {failSend = true;}};
}

test('webhook challenge requires the exact verify token; bad signatures and unmapped numbers fail before any storage', async () => {
  const f = fixture();
  const challenge = '&hub.mode=subscribe&hub.challenge=912';
  assert.equal((await f.worker.fetch(new Request('https://test.invalid/webhook?hub.verify_token=bad'+challenge))).status, 403);
  assert.equal(await (await f.worker.fetch(new Request('https://test.invalid/webhook?hub.verify_token=synthetic-verify-token'+challenge))).text(), '912');
  assert.equal((await f.webhook('bad','101',{text:'private'},true)).status, 401);
  assert.equal((await f.webhook('other','777',{text:'private'})).status, 403);
  assert.equal(f.cells.size, 0);
  assert.deepEqual(f.messages, []);
});

test('three numbers are mapped to separate tenants; automatic price and currency come only from each signed snapshot', async () => {
  const f=fixture();
  await f.push('alpha', f.snapshot());
  await f.push('beta', f.snapshot('EUR', 731));
  for (const [i,n] of ['101','102','201'].entries()) assert.equal((await f.webhook('in'+i,n,{sku:'milk'})).status, 200);
  assert.deepEqual(f.messages.map(x=>[x.phoneNumberId,x.text]), [['101','Milk: 12.50 USD'],['102','Milk: 12.50 USD'],['201','Milk: 7.31 EUR']]);
  assert.equal((await f.sync('alpha',{kind:'pull'})).threads.length, 2);
  assert.equal((await f.sync('beta',{kind:'pull'})).threads.length, 1);
  assert.deepEqual(await f.sync('beta',{kind:'pull'},keyA), {http:401});
});

test('unknown and free text off-list, discount, commitments, or regulated requests escalate and retain encrypted customer text', async () => {
  const f=fixture();
  await f.push('alpha', f.snapshot());
  for (const [i,value] of ['alpha private body','discount request','promise delivery','legal dispute','refund request'].entries())
    assert.equal((await f.webhook('msg'+i,'101',{text:value})).status, 200);
  await f.webhook('unknown','101',{sku:'unlisted'});
  assert.equal(f.messages.length, 0);
  const pulled=await f.sync('alpha',{kind:'pull'});
  assert.equal(pulled.escalations.length,6);
  assert.equal(pulled.escalations.find(x=>x.id==='unknown').category,'UNGROUNDED_PRICE');
  assert.match(JSON.stringify(pulled.threads),/alpha private body/);
  assert.doesNotMatch(JSON.stringify(f.cells.get('alpha')),/alpha private body|discount request/);
});

test('offline customer requests use last valid snapshot; tampered signature and revision rollback do not replace it', async () => {
  const f=fixture();
  await f.push('alpha', f.snapshot('USD', 1250, false, 3));
  const wrong = await signSnapshot(keyB,'alpha',f.snapshot('EUR',9999,false,4));
  assert.equal((await f.sync('alpha',{kind:'snapshot',snapshot:f.snapshot('EUR',9999,false,4),signature:wrong})).http,400);
  assert.equal((await f.push('alpha',f.snapshot('EUR',9999,false,2))).http,409);
  await f.webhook('off','101',{sku:'milk'}); await f.webhook('queue','101',{text:'private queued question'});
  assert.equal(f.messages[0].text,'Milk: 12.50 USD');
  const state = await f.sync('alpha',{kind:'pull'});
  assert.equal(state.escalations[0].id,'queue');
  assert.equal(state.snapshotRevision,3);
});

test('owner may approve, replace and decline explicitly; exact receipts disallow replay and cross-tenant dispatch', async () => {
  const f=fixture();
  await f.push('alpha',f.snapshot()); await f.push('beta',f.snapshot());
  for (const id of ['approve','edit','decline']) await f.webhook(id,'101',{text:'Ask owner'});
  assert.equal((await f.sync('beta',{kind:'review',id:'approve',decision:'approve',text:'wrong tenant'})).http,404);
  assert.deepEqual((await f.sync('alpha',{kind:'review',id:'approve',decision:'approve',text:'Owner reply'})).receipt,
    {incomingId:'approve',outgoingId:'out-1',status:'ACCEPTED_BY_TRANSPORT',category:'OWNER_APPROVED',costMinor:null,currency:null});
  assert.equal((await f.sync('alpha',{kind:'review',id:'approve',decision:'approve',text:'retry'})).http,409);
  assert.equal((await f.sync('alpha',{kind:'review',id:'edit',decision:'edit',text:'Edited owner reply'})).receipt.category,'OWNER_EDITED');
  assert.equal((await f.sync('alpha',{kind:'review',id:'decline',decision:'decline'})).receipt.status,'DECLINED');
  assert.deepEqual(f.messages.map(x=>x.text),['Owner reply','Edited owner reply']);
});

test('paused budget blocks automatic and approved sends but retains open work', async () => {
  const f=fixture();
  await f.push('alpha',f.snapshot('USD',1250,true));
  await f.webhook('paused','101',{sku:'milk'});
  const state=await f.sync('alpha',{kind:'pull'});
  assert.equal(state.escalations[0].category,'BUDGET_PAUSED');
  assert.equal((await f.sync('alpha',{kind:'review',id:'paused',decision:'edit',text:'Hello'})).http,409);
  assert.equal(f.messages.length,0);
});

test('incoming and sync replays do not dispatch again, even on an unknown send outcome', async () => {
  const f=fixture();
  await f.push('alpha',f.snapshot()); f.fail();
  await Promise.all([f.webhook('same','101',{sku:'milk'}),f.webhook('same','101',{sku:'milk'})]);
  assert.equal(f.messages.length,1);
  assert.equal((await f.sync('alpha',{kind:'pull'})).receipts[0].status,'OUTCOME_UNKNOWN');
  const wire = await seal(keyA,'alpha','request',{kind:'pull',seq:100});
  const pull=()=>f.worker.fetch(new Request('https://test.invalid/sync/alpha',{method:'POST',body:wire}));
  assert.equal((await pull()).status,200);
  assert.equal((await pull()).status,409);
});

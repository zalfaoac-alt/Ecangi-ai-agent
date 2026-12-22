import { createServer } from 'node:http';
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { ownerRoutes } from './owner-routes.mjs';

test('separate owner grants protect inbox searches and dispatch', async t => {
  const read = 'synthetic-read-grant-for-whatsapp';
  const send = 'synthetic-send-grant-for-whatsapp';
  const row = { id: 'test-message', body: 'Only a fixture' };
  const submitted = [];
  const owner = ownerRoutes({ readToken: read, sendToken: send,
    inbox: { search: () => [row], searchPage: () => ({ messages: [row], more: false }) },
    sender: { history: () => ({ messages: [], more: false }), send: async data => { submitted.push(data); return { status: 'accepted' }; } },
  });
  const server = createServer((req, res) => owner(req, res, req.url));
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  t.after(() => new Promise(resolve => server.close(resolve)));
  const post = (operation, token, body) => fetch('http://127.0.0.1:' + server.address().port + '/eagle/whatsapp/' + operation,
    { method: 'POST', headers: { Authorization: 'Bearer ' + token }, body: JSON.stringify(body) });
  const search = { from: '96170000123', query: '' };
  const draft = { id: 'synthetic-draft-id', recipient: search.from, text: 'exact text' };
  assert.equal((await post('search', send, search)).status, 403);
  assert.equal((await post('send', read, draft)).status, 403);
  assert.deepEqual(await (await post('search', read, search)).json(), { status: 'ok', messages: [row], anchor: row.id });
  assert.deepEqual(await (await post('send', send, draft)).json(), { status: 'accepted' });
  assert.deepEqual(submitted, [draft]);
});

test('conversation search merges inbound and outbound in date order and exposes incomplete coverage', async t => {
  const read = 'synthetic-read-grant-for-whatsapp';
  const send = 'synthetic-send-grant-for-whatsapp';
  const from = '96170000123';
  const inbound = { id: 'in', from, body: 'Question', timestamp: 3 };
  const outbound = { id: 'out', from, body: 'Answer', timestamp: 4, direction: 'outbound', delivery: 'accepted' };
  const owner = ownerRoutes({ readToken: read, sendToken: send,
    inbox: { search: () => [inbound], searchPage: () => ({ messages: [inbound], more: true }) },
    sender: { history: () => ({ messages: [outbound], more: false }) } });
  const server = createServer((req, res) => owner(req, res, req.url));
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  t.after(() => new Promise(resolve => server.close(resolve)));
  const response = await fetch('http://127.0.0.1:' + server.address().port + '/eagle/whatsapp/search',
    { method: 'POST', headers: { Authorization: 'Bearer ' + read }, body: JSON.stringify({ from, query: '', conversation: true }) });
  const body = await response.json();
  assert.equal(body.status, 'ok');
  assert.deepEqual(body.messages.map(m => [m.id, m.direction]), [['out', 'outbound'], ['in', 'inbound']]);
  assert.equal(body.anchor, 'in');
  assert.equal(body.partial, true);
});

test('filtered search cannot silently authorize an unseen newest inbound message', async t => {
  const token = 'synthetic-read-grant-for-whatsapp';
  const peer = '96170000123';
  const older = { id: 'older-invoice', from: peer, timestamp: 1, body: 'Please send an invoice' };
  const newest = { id: 'newer-cancellation', from: peer, timestamp: 2, body: 'Cancel the request' };
  const inbox = {
    search: () => [newest],
    searchPage: ({ query }) => ({ messages: query ? [older] : [newest,older], more: false }),
  };
  const owner = ownerRoutes({ inbox, readToken: token });
  const server = createServer((req,res) => owner(req,res,req.url));
  await new Promise(resolve => server.listen(0,'127.0.0.1',resolve));
  t.after(() => new Promise(resolve => server.close(resolve)));
  const search = async query => (await (await fetch('http://127.0.0.1:'+server.address().port+'/eagle/whatsapp/search',
    { method: 'POST', headers: { Authorization:'Bearer '+token },
      body: JSON.stringify({from:peer,query,conversation:true}) })).json());
  const filtered = await search('invoice');
  assert.deepEqual(filtered.messages.map(m=>m.id),['older-invoice']);
  assert.equal(filtered.partial,true);
  assert.equal(filtered.anchor,'');
  const full = await search('');
  assert.equal(full.anchor,newest.id);
  assert.ok(full.messages.some(m=>m.id===full.anchor && m.direction==='inbound'));
});

test('unfiltered conversation includes the newest inbound even after ten outbound attempts', async t => {
  const read = 'synthetic-read-grant-for-whatsapp';
  const send = 'synthetic-send-grant-for-whatsapp';
  const peer = '96170000123';
  const inbound = { id: 'latest-inbound', from: peer, timestamp: 1, body: 'Original request' };
  const outgoing = Array.from({length:10},(_,i)=>({id:'out-'+i,from:peer,timestamp:i+2,
    body:'Reply '+i,direction:'outbound',delivery:'delivered'}));
  const owner = ownerRoutes({readToken:read,sendToken:send,
    inbox:{search:()=>[inbound],searchPage:()=>({messages:[inbound],more:false})},
    sender:{history:()=>({messages:outgoing,more:false})}});
  const server=createServer((req,res)=>owner(req,res,req.url));
  await new Promise(resolve=>server.listen(0,'127.0.0.1',resolve));
  t.after(()=>new Promise(resolve=>server.close(resolve)));
  const response=await fetch('http://127.0.0.1:'+server.address().port+'/eagle/whatsapp/search',
    {method:'POST',headers:{Authorization:'Bearer '+read},body:JSON.stringify({from:peer,query:'',conversation:true})});
  const body=await response.json();
  assert.equal(body.messages.length,10);assert.equal(body.partial,true);
  assert.ok(body.messages.some(m=>m.id===body.anchor && m.direction==='inbound'));
});

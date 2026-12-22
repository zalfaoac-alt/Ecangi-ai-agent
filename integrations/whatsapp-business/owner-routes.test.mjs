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

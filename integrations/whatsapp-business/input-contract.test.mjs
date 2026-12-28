import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createHmac, randomBytes } from 'node:crypto';
import { createServer } from 'node:http';
import { ownerRoutes } from './owner-routes.mjs';
import { openInbox } from './inbox.mjs';
import { createWebhook } from './webhook.mjs';

const numberId = '1234500000';
const peer = '1234500001';
const appSecret = 'fixture-secret';
const readToken = 'fixture-read-grant-for-an-inmemory-test';

async function listen(t, server) {
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  t.after(() => new Promise(resolve => server.close(resolve)));
  return `http://127.0.0.1:${server.address().port}`;
}

function message(id, from) {
  return { id, from, timestamp: '1730000000', type: 'text', text: { body: 'synthetic' } };
}

function envelope(messages) {
  return JSON.stringify({ object: 'whatsapp_business_account', entry: [{ changes: [{ field: 'messages',
    value: { messaging_product: 'whatsapp', metadata: { phone_number_id: numberId }, messages },
  }] }] });
}

function postSearch(url, body) {
  return fetch(url + '/eagle/whatsapp/search', { method: 'POST',
    headers: { Authorization: 'Bearer ' + readToken }, body });
}

test('documented empty read and send grants disable routes rather than prevent startup', async t => {
  const route = ownerRoutes({ inbox: {}, readToken: '', sendToken: '' });
  const url = await listen(t, createServer((req, res) => route(req, res, req.url)));
  for (const path of ['search', 'send', 'status']) {
    const response = await fetch(`${url}/eagle/whatsapp/${path}`, { method: 'POST', body: '{}' });
    assert.equal(response.status, 403);
  }
  assert.throws(() => ownerRoutes({ inbox: {}, readToken: ' ' }), /Invalid owner token/);
});

test('malformed numeric sender in a signed fixture does not block a valid sibling', async t => {
  const inbox = openInbox(':memory:', randomBytes(32), numberId);
  t.after(() => inbox.close());
  const url = await listen(t, createWebhook({ appSecret, verifyToken: 'fixture', numberId, inbox }));
  const body = envelope([message('valid', peer), message('invalid', Number(peer))]);
  const signature = 'sha256=' + createHmac('sha256', appSecret).update(body).digest('hex');
  const response = await fetch(url + '/webhooks/whatsapp', { method: 'POST', body,
    headers: { 'X-Hub-Signature-256': signature } });
  assert.equal(response.status, 200);
  assert.deepEqual(inbox.search({ from: peer }).map(row => row.id), ['valid']);
});

test('invalid owner search peer type is rejected as client input, not transient service failure', async t => {
  const inbox = openInbox(':memory:', randomBytes(32), numberId);
  t.after(() => inbox.close());
  const route = ownerRoutes({ readToken, inbox });
  const url = await listen(t, createServer((req, res) => route(req, res, req.url)));
  const response = await postSearch(url, JSON.stringify({ from: Number(peer), query: '' }));
  assert.equal(response.status, 400);
  const valid = await postSearch(url, JSON.stringify({ from: peer, query: '' }));
  assert.equal(valid.status, 200);
  assert.deepEqual((await valid.json()).messages, []);
});

test('null and non-object owner payloads return a client validation error', async t => {
  const route = ownerRoutes({ readToken, inbox: {} });
  const url = await listen(t, createServer((req, res) => route(req, res, req.url)));
  for (const body of ['null', '[]', '42', '"text"']) {
    const response = await postSearch(url, body);
    assert.equal(response.status, 400);
    assert.equal((await response.json()).status, 'invalid_request');
  }
});

import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createHmac, randomBytes } from 'node:crypto';
import { mkdtempSync, readFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { openInbox } from './inbox.mjs';
import { createWebhook } from './webhook.mjs';
import { createSender } from './sender.mjs';
import { ownerRoutes } from './owner-routes.mjs';

const secret = 'synthetic-app-secret';
const verifyToken = 'synthetic-verify';
const numberId = '1234567890';
const sender = '96170000123';
const text = 'موعد التسليم الخميس, synthetic test';
function message(id = 'wamid.fixture', phone = numberId) {
  return JSON.stringify({ object: 'whatsapp_business_account', entry: [{ changes: [{
    field: 'messages',
    value: { messaging_product: 'whatsapp', metadata: { phone_number_id: phone },
      messages: [{ id, from: sender, timestamp: '1730000000', type: 'text', text: { body: text } }] },
  }] }] });
}
async function start(t, inbox, options = {}) {
  const server = createWebhook({ appSecret: secret, verifyToken, numberId, inbox, ...options });
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  t.after(() => new Promise(resolve => server.close(resolve)));
  return 'http://127.0.0.1:' + server.address().port + '/webhooks/whatsapp';
}
function post(url, body, signature = 'sha256=' + createHmac('sha256', secret).update(body).digest('hex')) {
  return fetch(url, { method: 'POST', body, headers: { 'X-Hub-Signature-256': signature } });
}

test('Meta challenge needs the correct verify token', async t => {
  const url = await start(t, {});
  const suffix = '?hub.mode=subscribe&hub.challenge=112233&hub.verify_token=';
  assert.equal((await fetch(url + suffix + 'wrong')).status, 403);
  const reply = await fetch(url + suffix + verifyToken);
  assert.equal(reply.status, 200);
  assert.equal(await reply.text(), '112233');
});

test('wrong signature and other phone number cannot add a message', async t => {
  const inbox = openInbox(':memory:', randomBytes(32), numberId);
  t.after(() => inbox.close());
  const url = await start(t, inbox);
  assert.equal((await post(url, message(), 'sha256=' + '0'.repeat(64))).status, 401);
  assert.equal((await post(url, message('wamid.other', '9876543210'))).status, 200);
  assert.deepEqual(inbox.search({ from: sender }), []);
});

test('authorized event is durable, encrypted, searchable by sender and deduplicated', async t => {
  const dir = mkdtempSync(join(tmpdir(), 'eagle-wa-'));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  const file = join(dir, 'inbox.sqlite');
  const key = randomBytes(32);
  const inbox = openInbox(file, key, numberId);
  const url = await start(t, inbox);
  assert.equal((await post(url, message())).status, 200);
  assert.equal((await post(url, message())).status, 200);
  inbox.close();
  const reopened = openInbox(file, key, numberId);
  try {
    assert.deepEqual(reopened.search({ from: sender, query: 'الخميس' }).map(record => record.body), [text]);
    assert.deepEqual(reopened.search({ from: '96170000124' }), []);
    assert.equal(readFileSync(file).includes(Buffer.from(text)), false);
    assert.equal(readFileSync(file).includes(Buffer.from(sender)), false);
  } finally { reopened.close(); }
});

test('storage failure tells Meta to retry instead of acknowledging receipt', async t => {
  const url = await start(t, { store() { throw new Error('fixture'); } });
  assert.equal((await post(url, message())).status, 503);
});

test('only matching signed Meta receipts update delivery and reads never dispatch', async t => {
  const inbox = openInbox(':memory:', randomBytes(32), numberId);
  const id = 'fixture-draft-0001';
  const emittedId = 'wamid.delivery-fixture';
  const sendToken = 'synthetic-send-grant-delivery-fixture';
  const readToken = 'synthetic-read-grant-delivery-fixture';
  let dispatches = 0;
  const service = createSender({ file: ':memory:', key: randomBytes(32), token: 'synthetic', numberId,
    version: 'v99.0', inbox, now: () => 1730000000000, confirm: async () => true,
    request: async () => { dispatches++; return Response.json({ messages: [{ id: emittedId }] }); } });
  t.after(() => { service.close(); inbox.close(); });
  const owner = ownerRoutes({ inbox, sender: service, readToken, sendToken });
  const url = await start(t, inbox, { sender: service, owner });
  const event = (status, phone = numberId, recipient = sender, providerId = emittedId) =>
    JSON.stringify({ object: 'whatsapp_business_account', entry: [{ changes: [{ field: 'messages', value: {
      messaging_product: 'whatsapp', metadata: { phone_number_id: phone },
      statuses: [{ id: providerId, status, recipient_id: recipient }],
    } }] }] });
  const lookup = token => fetch(new URL('/eagle/whatsapp/status', url), { method: 'POST',
    headers: { Authorization: 'Bearer ' + token }, body: JSON.stringify({ id }) });
  const state = async () => (await (await lookup(sendToken)).json()).status;

  assert.equal((await post(url, message())).status, 200);
  assert.equal((await service.send({ id, recipient: sender, text, anchor: 'wamid.fixture' })).status, 'accepted');
  assert.equal((await lookup(readToken)).status, 403);
  assert.equal(await state(), 'accepted');
  assert.equal((await post(url, event('delivered'), 'sha256=' + '0'.repeat(64))).status, 401);
  await post(url, event('delivered', '9876543210'));
  await post(url, event('delivered', numberId, '96170000124'));
  await post(url, event('delivered', numberId, sender, 'wamid.unrelated'));
  assert.equal(await state(), 'accepted');
  assert.equal((await post(url, event('delivered'))).status, 200);
  assert.equal(await state(), 'delivered');
  await post(url, event('sent'));
  assert.equal(await state(), 'delivered');
  const search = await fetch(new URL('/eagle/whatsapp/search', url), { method: 'POST',
    headers: { Authorization: 'Bearer ' + readToken },
    body: JSON.stringify({ from: sender, query: '', conversation: true }) });
  const conversation = await search.json();
  assert.equal(conversation.schema, 2);
  assert.equal(conversation.messages.length, 2);
  assert.equal(conversation.messages.find(row => row.direction === 'outbound').delivery, 'delivered');
  assert.equal(conversation.messages.find(row => row.direction === 'inbound').id, 'wamid.fixture');
  assert.equal(dispatches, 1);
});

test('bounded inbox search reports results beyond the page instead of claiming exhaustive search', () => {
  const inbox = openInbox(':memory:', randomBytes(32), numberId);
  try {
    inbox.store(Array.from({ length: 1001 }, (_, i) => ({ id: 'fixture-' + i, from: sender,
      timestamp: i, body: i === 0 ? 'oldest-only' : 'recent message' })));
    assert.equal(inbox.searchPage({ from: sender, query: 'oldest-only' }).more, true);
    assert.equal(inbox.searchPage({ from: sender, query: 'oldest-only' }).messages.length, 0);
    const recent = inbox.searchPage({ from: sender, query: 'recent', limit: 10 });
    assert.equal(recent.messages.length, 10);
    assert.equal(recent.more, true);
  } finally { inbox.close(); }
});

test('a business inbox cannot be opened under a different number or encryption key', async t => {
  const dir = mkdtempSync(join(tmpdir(), 'eagle-wa-business-scope-'));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  const path = join(dir, 'messages.sqlite');
  const key = randomBytes(32);
  const inbox = openInbox(path, key, numberId);
  inbox.store([{ id: 'fixture', from: sender, timestamp: 1730000000, body: 'Private fixture' }]);
  inbox.close();
  let unexpected;
  try {
    assert.throws(() => { unexpected = openInbox(path, key, '9876543210'); }, /binding/i);
    assert.throws(() => { unexpected = openInbox(path, randomBytes(32), numberId); }, /binding/i);
  } finally { unexpected?.close(); }
  const reopened = openInbox(path, key, numberId);
  try { assert.equal(reopened.search({ from: sender })[0].body, 'Private fixture'); }
  finally { reopened.close(); }
});

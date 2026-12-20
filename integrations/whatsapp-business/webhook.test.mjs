import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createHmac, randomBytes } from 'node:crypto';
import { mkdtempSync, readFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { openInbox } from './inbox.mjs';
import { createWebhook } from './webhook.mjs';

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
async function start(t, inbox) {
  const server = createWebhook({ appSecret: secret, verifyToken, numberId, inbox });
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
  const inbox = openInbox(':memory:', randomBytes(32));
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
  const inbox = openInbox(file, key);
  const url = await start(t, inbox);
  assert.equal((await post(url, message())).status, 200);
  assert.equal((await post(url, message())).status, 200);
  inbox.close();
  const reopened = openInbox(file, key);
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

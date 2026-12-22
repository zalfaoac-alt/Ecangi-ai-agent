import { test } from 'node:test';
import assert from 'node:assert/strict';
import { randomBytes } from 'node:crypto';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { createSender } from './sender.mjs';

const draft = { id: 'test-draft-fixed-01', recipient: '96170000123', text: 'الموعد الخميس.', anchor: 'wamid.inbound-fixture' };
const time = 1_730_000_000_000;
function options(extra) {
  return { file: ':memory:', key: randomBytes(32), token: 'fixture', numberId: '1234567890',
    version: 'v99.0', now: () => time, inbox: { search: () => [{ id: draft.anchor, timestamp: time / 1000 }] },
    confirm: async () => true, request: async () => Response.json({ messages: [{ id: 'wamid.fixture' }] }), ...extra };
}

test('refusal and a closed customer service window send no requests', async t => {
  let calls = 0;
  const request = async () => { calls++; };
  const denied = createSender(options({ request, confirm: async () => false }));
  const closed = createSender(options({ request, inbox: { search: () => [] } }));
  t.after(() => { denied.close(); closed.close(); });
  assert.equal((await denied.send(draft)).status, 'denied');
  assert.equal((await closed.send(draft)).status, 'template_required');
  assert.equal(calls, 0);
});

test('overlapping sends dispatch once, with the exact text and recipient shown for consent', async t => {
  const requests = [];
  const sender = createSender(options({
    confirm: async shown => {
      assert.deepEqual(shown, draft);
      assert.equal(Object.isFrozen(shown), true);
      return true;
    },
    request: async (url, req) => {
      requests.push([url, JSON.parse(req.body)]);
      return Response.json({ messages: [{ id: 'wamid.fixture' }] });
    },
  }));
  t.after(() => sender.close());
  const results = await Promise.all([sender.send(draft), sender.send(draft)]);
  assert.equal(results.filter(r => r.status === 'accepted').length, 1);
  assert.equal(requests.length, 1);
  assert.equal(requests[0][0], 'https://graph.facebook.com/v99.0/1234567890/messages');
  assert.equal(requests[0][1].to, draft.recipient);
  assert.equal(requests[0][1].text.body, draft.text);
  assert.equal((await sender.send({ ...draft, text: 'changed' })).status, 'draft_conflict');
});

test('lost response stays unknown after restart and is never retried', async t => {
  const dir = mkdtempSync(join(tmpdir(), 'eagle-wa-send-'));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  let calls = 0;
  const settings = options({ file: join(dir, 'outbox.sqlite'), request: async () => { calls++; throw new Error('timeout'); } });
  const first = createSender(settings);
  assert.equal((await first.send(draft)).status, 'outcome_unknown');
  first.close();
  const next = createSender(settings);
  try {
    assert.equal((await next.send(draft)).status, 'outcome_unknown');
    assert.equal(calls, 1);
  } finally { next.close(); }
});

test('a stop while approval is pending prevents dispatch', async t => {
  const stop = new AbortController();
  let requests = 0;
  const sender = createSender(options({
    confirm: async () => { stop.abort(); return true; },
    request: async () => { requests++; },
  }));
  t.after(() => sender.close());
  assert.equal((await sender.send(draft, stop.signal)).status, 'stopped');
  assert.equal(requests, 0);
});

test('a delivery event arriving before the Graph response remains visible after restart', async t => {
  const dir = mkdtempSync(join(tmpdir(), 'eagle-wa-delivery-'));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  const messageId = 'wamid.fixture-earlier';
  const settings = options({ file: join(dir, 'outbox.sqlite'), request: async () => {
    sender.recordReceipts([{ id: messageId, recipient_id: draft.recipient, status: 'read' }]);
    return Response.json({ messages: [{ id: messageId }] });
  } });
  const sender = createSender(settings);
  assert.equal((await sender.send(draft)).status, 'accepted');
  sender.close();
  const reopened = createSender(settings);
  try {
    assert.deepEqual(reopened.status(draft.id), { status: 'read' });
    assert.deepEqual(await reopened.send(draft), { status: 'read' });
  } finally { reopened.close(); }
});

test('read-only conversation contains encrypted outbound attempts and their truthful statuses after reopen', async t => {
  const dir = mkdtempSync(join(tmpdir(), 'eagle-wa-history-'));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  const file = join(dir, 'outbox.sqlite');
  const settings = options({ file });
  const first = createSender(settings);
  assert.equal((await first.send(draft)).status, 'accepted');
  first.recordReceipts([{ id: 'wamid.fixture', recipient_id: draft.recipient, status: 'delivered' }]);
  first.close();
  const reopened = createSender(settings);
  try {
    const result = reopened.history({ from: draft.recipient, query: '', limit: 10 });
    assert.equal(result.messages.length, 1);
    assert.equal(result.messages[0].body, draft.text);
    assert.equal(result.messages[0].direction, 'outbound');
    assert.equal(result.messages[0].delivery, 'delivered');
    assert.equal(reopened.history({ from: '96170000124', query: '', limit: 10 }).messages.length, 0);
    assert.equal(reopened.history({ from: draft.recipient, query: 'غير موجود', limit: 10 }).messages.length, 0);
    assert.throws(() => createSender({ ...settings, numberId: '9876543210' }), /binding/i);
    const { readFileSync } = await import('node:fs');
    const raw = readFileSync(file);
    assert.equal(raw.includes(Buffer.from(draft.text)), false);
    assert.equal(raw.includes(Buffer.from(draft.recipient)), false);
  } finally { reopened.close(); }
});

test('lost outcome remains a labelled attempt, never confirmation or repeated send', async t => {
  let calls = 0;
  const sender = createSender(options({ request: async () => { calls++; throw new Error('timeout'); } }));
  t.after(() => sender.close());
  assert.equal((await sender.send(draft)).status, 'outcome_unknown');
  const item = sender.history({ from: draft.recipient, query: '', limit: 10 }).messages[0];
  assert.equal(item.delivery, 'outcome_unknown');
  assert.equal(item.direction, 'outbound');
  assert.equal((await sender.send(draft)).status, 'outcome_unknown');
  assert.equal(calls, 1);
});

test('wrong storage key cannot reopen an accepted outbox and dispatch the same draft again', async t => {
  const dir = mkdtempSync(join(tmpdir(), 'eagle-wa-key-scope-'));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  let calls = 0;
  const settings = options({ file: join(dir, 'outbox.sqlite'), request: async () => {
    calls++;
    return Response.json({ messages: [{ id: 'wamid.key-scope' }] });
  } });
  const first = createSender(settings);
  assert.equal((await first.send(draft)).status, 'accepted');
  first.close();
  let unexpected;
  try {
    assert.throws(() => { unexpected = createSender({ ...settings, key: randomBytes(32) }); }, /binding/i);
  } finally { unexpected?.close(); }
  const reopened = createSender(settings);
  try {
    assert.equal((await reopened.send(draft)).status, 'already_accepted');
    assert.equal(calls, 1);
  } finally { reopened.close(); }
});

test('new inbound context while awaiting approval refuses the stale draft without claiming it', async t => {
  let latest = 'new-inbound';
  let calls = 0;
  const sender = createSender(options({ inbox: { search: () => [{ id: latest, timestamp: time / 1000 }] },
    confirm: async () => { latest = 'changed-inbound'; return true; },
    request: async () => { calls++; return Response.json({ messages: [{ id: 'wamid.stale' }] }); } }));
  t.after(() => sender.close());
  const result = await sender.send({ ...draft, anchor: 'new-inbound' });
  assert.equal(result.status, 'stale_conversation');
  assert.equal(sender.status(draft.id).status, 'not_found');
  assert.equal(calls, 0);
});

test('a new draft ID cannot bypass recipient, anchor and text deduplication', async t => {
  let calls = 0;
  const sender = createSender(options({ request: async () => {
    calls++;
    return Response.json({ messages: [{ id: 'wamid.dedup' }] });
  } }));
  t.after(() => sender.close());
  assert.equal((await sender.send(draft)).status, 'accepted');
  assert.equal((await sender.send({ ...draft, id: 'different-draft-1234' })).status, 'draft_conflict');
  assert.equal(calls, 1);
});

test('missing or stale inbound anchors never dispatch a new request', async t => {
  let calls = 0;
  const sender = createSender(options({ request: async () => { calls++; } }));
  t.after(() => sender.close());
  const { anchor: omitted, ...withoutAnchor } = draft;
  assert.equal((await sender.send(withoutAnchor)).status, 'invalid_draft');
  assert.equal((await sender.send({ ...draft, anchor: 'previous-message' })).status, 'stale_conversation');
  assert.equal(calls, 0);
});

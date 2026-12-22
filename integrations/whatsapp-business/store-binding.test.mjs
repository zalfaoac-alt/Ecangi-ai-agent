import { DatabaseSync } from 'node:sqlite';
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { randomBytes } from 'node:crypto';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { openInbox } from './inbox.mjs';
import { createSender } from './sender.mjs';

test('nonempty unbound legacy stores are refused without deleting their records', t => {
  const dir = mkdtempSync(join(tmpdir(), 'eagle-wa-legacy-scope-'));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  const key = randomBytes(32);
  const inboxFile = join(dir, 'inbox.sqlite');
  const previousInbox = new DatabaseSync(inboxFile);
  previousInbox.exec(`CREATE TABLE inbox(fingerprint TEXT PRIMARY KEY, sender_tag TEXT NOT NULL,
    received INTEGER NOT NULL, sealed BLOB NOT NULL) STRICT;
    INSERT INTO inbox VALUES ('id','peer',1,x'0102')`);
  previousInbox.close();
  assert.throws(() => openInbox(inboxFile, key, '1234567890'), /legacy store/);
  const checkInbox = new DatabaseSync(inboxFile);
  assert.equal(checkInbox.prepare('SELECT COUNT(*) AS n FROM inbox').get().n, 1);
  checkInbox.close();
  const outboxFile = join(dir, 'outbox.sqlite');
  const previousOutbox = new DatabaseSync(outboxFile);
  previousOutbox.exec(`CREATE TABLE dispatches(draft TEXT PRIMARY KEY, payload TEXT NOT NULL,
    accepted INTEGER NOT NULL) STRICT; INSERT INTO dispatches VALUES ('previous','payload',1)`);
  previousOutbox.close();
  assert.throws(() => createSender({ file: outboxFile, key, token: 'fixture', numberId: '1234567890',
    version: 'v99.0', inbox: {}, confirm: async () => true }), /legacy store/);
  const checkOutbox = new DatabaseSync(outboxFile);
  assert.equal(checkOutbox.prepare('SELECT accepted FROM dispatches').get().accepted, 1);
  checkOutbox.close();
});

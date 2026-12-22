import { createCipheriv, createDecipheriv, createHmac, randomBytes } from 'node:crypto';
import { DatabaseSync } from 'node:sqlite';
import { bindStore } from './store-binding.mjs';

const windowMs = 24 * 60 * 60 * 1000;
const validNumber = /^\d{5,20}$/;
const validDraftId = /^[a-zA-Z0-9_-]{16,100}$/;
const receiptStates = ['sent', 'failed', 'delivered', 'read'];

export function createSender({ file, key, token, numberId, version, inbox, confirm,
  request = fetch, now = Date.now }) {
  if (!Buffer.isBuffer(key) || key.length !== 32 || !token || !/^\d{5,30}$/.test(numberId ?? '') ||
      !/^v\d+\.\d+$/.test(version ?? '') || typeof confirm !== 'function' || !inbox) {
    throw new Error('Send requires explicit Meta configuration, inbox and trusted owner confirmation');
  }
  const db = new DatabaseSync(file);
  db.exec(`CREATE TABLE IF NOT EXISTS dispatches (
    draft TEXT PRIMARY KEY, payload TEXT NOT NULL, accepted INTEGER NOT NULL
  ) STRICT;
  CREATE TABLE IF NOT EXISTS dispatch_receipts (
    draft TEXT PRIMARY KEY, receipt TEXT NOT NULL
  ) STRICT;
  CREATE TABLE IF NOT EXISTS delivery (
    receipt TEXT PRIMARY KEY, rank INTEGER NOT NULL
  ) STRICT;
  CREATE TABLE IF NOT EXISTS conversation_attempts (
    draft TEXT PRIMARY KEY, peer TEXT NOT NULL, created INTEGER NOT NULL, sealed BLOB NOT NULL
  ) STRICT;
  CREATE INDEX IF NOT EXISTS conversation_peer_order ON conversation_attempts(peer, created DESC);
  CREATE TABLE IF NOT EXISTS dispatch_intents (intent TEXT PRIMARY KEY, draft TEXT NOT NULL) STRICT`);
  try { bindStore(db, key, numberId, 'outbox'); }
  catch (error) { db.close(); throw error; }
  const claim = db.prepare('INSERT OR IGNORE INTO dispatches VALUES (?, ?, 0)');
  const claimIntent = db.prepare('INSERT OR IGNORE INTO dispatch_intents VALUES (?, ?)');
  const priorIntent = db.prepare('SELECT draft FROM dispatch_intents WHERE intent = ?');
  const archive = db.prepare('INSERT INTO conversation_attempts VALUES (?, ?, ?, ?)');
  const historyRows = db.prepare(`SELECT a.*, dispatches.accepted, delivery.rank FROM conversation_attempts a
    JOIN dispatches USING (draft) LEFT JOIN dispatch_receipts USING (draft)
    LEFT JOIN delivery USING (receipt) WHERE a.peer = ? ORDER BY a.created DESC, a.rowid DESC LIMIT 1001`);
  const previous = db.prepare('SELECT payload, accepted FROM dispatches WHERE draft = ?');
  const accept = db.prepare('UPDATE dispatches SET accepted = 1 WHERE draft = ?');
  const bind = db.prepare('INSERT INTO dispatch_receipts VALUES (?, ?)');
  const updateReceipt = db.prepare(`INSERT INTO delivery VALUES (?, ?)
    ON CONFLICT(receipt) DO UPDATE SET rank = MAX(delivery.rank, excluded.rank)`);
  const lookup = db.prepare(`SELECT dispatches.accepted, delivery.rank FROM dispatches
    LEFT JOIN dispatch_receipts USING (draft) LEFT JOIN delivery USING (receipt) WHERE dispatches.draft = ?`);
  const tag = (domain, value) => createHmac('sha256', key).update(domain).update('\0').update(value).digest('hex');
  const receiptTag = (message, recipient) => tag('receipt', JSON.stringify([numberId, message, recipient]));
  const peerTag = recipient => tag('conversation-peer', JSON.stringify([numberId, recipient]));
  const archiveAad = (draft, peer, created) => Buffer.from(JSON.stringify(['whatsapp-attempt-v1', draft, peer, created]));

  function sealedText(text, draft, peer, created) {
    const iv = randomBytes(12);
    const cipher = createCipheriv('aes-256-gcm', key, iv);
    cipher.setAAD(archiveAad(draft, peer, created));
    const encrypted = Buffer.concat([cipher.update(text, 'utf8'), cipher.final()]);
    return Buffer.concat([iv, cipher.getAuthTag(), encrypted]);
  }

  function openedText(row) {
    const bytes = Buffer.from(row.sealed);
    const cipher = createDecipheriv('aes-256-gcm', key, bytes.subarray(0, 12));
    cipher.setAAD(archiveAad(row.draft, row.peer, row.created));
    cipher.setAuthTag(bytes.subarray(12, 28));
    return Buffer.concat([cipher.update(bytes.subarray(28)), cipher.final()]).toString('utf8');
  }

  function reserve(draft, payload, recipient, text, intent) {
    const peer = peerTag(recipient);
    const created = Math.floor(now() / 1000);
    db.exec('BEGIN IMMEDIATE');
    try {
      if (claimIntent.run(intent, draft).changes !== 1) {
        db.exec('ROLLBACK');
        return false;
      }
      const claimed = claim.run(draft, payload).changes === 1;
      if (!claimed) {
        db.exec('ROLLBACK');
        return false;
      }
      archive.run(draft, peer, created, sealedText(text, draft, peer, created));
      db.exec('COMMIT');
      return claimed;
    } catch (error) {
      db.exec('ROLLBACK');
      throw error;
    }
  }
  const prior = (id, payload) => {
    const record = previous.get(id);
    if (!record) return null;
    if (record.payload !== payload) return { status: 'draft_conflict' };
    return { status: receiptStates[lookup.get(id)?.rank] ??
      (record.accepted ? 'already_accepted' : 'outcome_unknown') };
  };
  function conversationFailure(recipient, anchor) {
    const last = inbox.search({ from: recipient, limit: 1 })[0];
    if (!last || !Number.isSafeInteger(last.timestamp)) return "template_required";
    const age = now() - last.timestamp * 1000;
    if (age < 0 || age >= windowMs) return 'template_required';
    return last.id === anchor ? null : 'stale_conversation';
  }

  return {
    history({ from, query = '', limit = 10 }) {
      if (typeof from !== 'string' || !validNumber.test(from) ||
          typeof query !== 'string' || query.length > 200 || !Number.isInteger(limit) || limit < 1 || limit > 100) {
        throw new Error('Invalid conversation search');
      }
      const needle = query.normalize('NFKC').toLowerCase();
      const messages = [];
      let scanned = 0;
      for (const row of historyRows.iterate(peerTag(from))) {
        if (++scanned > 1000) return { messages, more: true };
        const body = openedText(row);
        if (!body.normalize('NFKC').toLowerCase().includes(needle)) continue;
        if (messages.length === limit) return { messages, more: true };
        messages.push({ id: row.draft, from, timestamp: row.created, body, direction: 'outbound',
          delivery: receiptStates[row.rank] ?? (row.accepted ? 'accepted' : 'outcome_unknown') });
      }
      return { messages, more: false };
    },
    status(id) {
      if (typeof id !== 'string' || !validDraftId.test(id)) return { status: 'invalid_draft' };
      const record = lookup.get(tag('draft', id));
      if (!record) return { status: 'not_found' };
      return { status: receiptStates[record.rank] ?? (record.accepted ? 'accepted' : 'outcome_unknown') };
    },
    recordReceipts(receipts) {
      for (const { id, recipient_id: recipient, status } of receipts) {
        if (typeof id !== 'string' || !id || id.length > 512 ||
            typeof recipient !== 'string' || !validNumber.test(recipient)) continue;
        const rank = receiptStates.indexOf(status);
        if (rank >= 0) updateReceipt.run(receiptTag(id, recipient), rank);
      }
    },
    async send(draft, signal) {
      if (signal?.aborted) return { status: 'stopped' };
      const { id, recipient, text, anchor, origin, approval } = draft ?? {};
      if (typeof id !== 'string' || !validDraftId.test(id) ||
          typeof recipient !== 'string' || !validNumber.test(recipient) ||
          typeof text !== 'string' || !text.trim() || text.length > 4096 ||
          typeof anchor !== 'string' || !anchor || anchor.length > 512) {
        return { status: 'invalid_draft' };
      }
      const draftTag = tag('draft', id);
      const payload = tag('payload', JSON.stringify([numberId, recipient, text, anchor]));
      const intent = tag('intent', JSON.stringify([numberId, recipient, anchor, text]));
      const existing = prior(draftTag, payload);
      if (existing) return existing;
      if (priorIntent.get(intent)?.draft) return { status: 'draft_conflict' };
      const before = conversationFailure(recipient, anchor);
      if (before) return { status: before };
      const review = origin == null ? { id, recipient, text, anchor } : { id, recipient, text, anchor, origin };
      if (await confirm(Object.freeze(review), approval) !== true) return { status: 'denied' };
      if (signal?.aborted) return { status: 'stopped' };
      const after = conversationFailure(recipient, anchor);
      if (after) return { status: after };
      if (!reserve(draftTag, payload, recipient, text, intent)) {
        return prior(draftTag, payload) ?? { status: 'draft_conflict' };
      }
      try {
        const result = await request('https://graph.facebook.com/' + version + '/' + numberId + '/messages', {
          method: 'POST', headers: { Authorization: 'Bearer ' + token, 'Content-Type': 'application/json' },
          body: JSON.stringify({ messaging_product: 'whatsapp', recipient_type: 'individual',
            to: recipient, type: 'text', text: { body: text, preview_url: false } }),
          redirect: 'error', signal: AbortSignal.any([AbortSignal.timeout(10_000), ...(signal ? [signal] : [])]),
        });
        if (!result.ok) return { status: 'outcome_unknown' };
        const messageId = (await result.json())?.messages?.[0]?.id;
        if (typeof messageId !== 'string' || !messageId.trim() || messageId.length > 512) {
          return { status: 'outcome_unknown' };
        }
        db.exec('BEGIN IMMEDIATE');
        try {
          bind.run(draftTag, receiptTag(messageId, recipient));
          accept.run(draftTag);
          db.exec('COMMIT');
        } catch (error) {
          db.exec('ROLLBACK');
          throw error;
        }
        return { status: 'accepted', messageId };
      } catch {
        return { status: 'outcome_unknown' };
      }
    },
    close() { db.close(); },
  };
}

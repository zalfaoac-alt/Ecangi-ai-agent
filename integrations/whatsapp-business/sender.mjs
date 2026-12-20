import { createHmac } from 'node:crypto';
import { DatabaseSync } from 'node:sqlite';

const windowMs = 24 * 60 * 60 * 1000;
const validNumber = /^\d{5,20}$/;

export function createSender({ file, key, token, numberId, version, inbox, confirm,
  request = fetch, now = Date.now }) {
  if (!Buffer.isBuffer(key) || key.length !== 32 || !token || !/^\d{5,30}$/.test(numberId ?? '') ||
      !/^v\d+\.\d+$/.test(version ?? '') || typeof confirm !== 'function' || !inbox) {
    throw new Error('Send requires explicit Meta configuration, inbox and trusted owner confirmation');
  }
  const db = new DatabaseSync(file);
  db.exec(`CREATE TABLE IF NOT EXISTS dispatches (
    draft TEXT PRIMARY KEY, payload TEXT NOT NULL, accepted INTEGER NOT NULL
  ) STRICT`);
  const claim = db.prepare('INSERT OR IGNORE INTO dispatches VALUES (?, ?, 0)');
  const previous = db.prepare('SELECT payload, accepted FROM dispatches WHERE draft = ?');
  const accept = db.prepare('UPDATE dispatches SET accepted = 1 WHERE draft = ?');
  const tag = (domain, value) => createHmac('sha256', key).update(domain).update('\0').update(value).digest('hex');
  const prior = (id, payload) => {
    const record = previous.get(id);
    if (!record) return null;
    if (record.payload !== payload) return { status: 'draft_conflict' };
    return { status: record.accepted ? 'already_accepted' : 'outcome_unknown' };
  };
  function inWindow(recipient) {
    const last = inbox.search({ from: recipient, limit: 1 })[0];
    if (!last || !Number.isSafeInteger(last.timestamp)) return false;
    const age = now() - last.timestamp * 1000;
    return age >= 0 && age < windowMs;
  }

  return {
    async send(draft, signal) {
      if (signal?.aborted) return { status: 'stopped' };
      const { id, recipient, text } = draft ?? {};
      if (typeof id !== 'string' || !/^[a-zA-Z0-9_-]{16,100}$/.test(id) ||
          typeof recipient !== 'string' || !validNumber.test(recipient) ||
          typeof text !== 'string' || !text.trim() || text.length > 4096) {
        return { status: 'invalid_draft' };
      }
      const draftTag = tag('draft', id);
      const payload = tag('payload', JSON.stringify([numberId, recipient, text]));
      const existing = prior(draftTag, payload);
      if (existing) return existing;
      if (!inWindow(recipient)) return { status: 'template_required' };
      if (await confirm(Object.freeze({ id, recipient, text })) !== true) return { status: 'denied' };
      if (signal?.aborted) return { status: 'stopped' };
      if (!inWindow(recipient)) return { status: 'template_required' };
      if (claim.run(draftTag, payload).changes !== 1) return prior(draftTag, payload);
      try {
        const result = await request('https://graph.facebook.com/' + version + '/' + numberId + '/messages', {
          method: 'POST', headers: { Authorization: 'Bearer ' + token, 'Content-Type': 'application/json' },
          body: JSON.stringify({ messaging_product: 'whatsapp', recipient_type: 'individual',
            to: recipient, type: 'text', text: { body: text, preview_url: false } }),
          redirect: 'error', signal: AbortSignal.any([AbortSignal.timeout(10_000), ...(signal ? [signal] : [])]),
        });
        if (!result.ok) return { status: 'outcome_unknown' };
        const messageId = (await result.json())?.messages?.[0]?.id;
        if (typeof messageId !== 'string' || !messageId.trim()) return { status: 'outcome_unknown' };
        accept.run(draftTag);
        return { status: 'accepted', messageId };
      } catch {
        return { status: 'outcome_unknown' };
      }
    },
    close() { db.close(); },
  };
}

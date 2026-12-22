import { DatabaseSync } from 'node:sqlite';
import { bindStore } from './store-binding.mjs';
import { createCipheriv, createDecipheriv, createHmac, randomBytes } from 'node:crypto';

export function openInbox(path, key, numberId) {
  if (!Buffer.isBuffer(key) || key.length !== 32) throw new Error('A 32-byte inbox key is required');
  const db = new DatabaseSync(path);
  db.exec(`CREATE TABLE IF NOT EXISTS inbox (
    fingerprint TEXT PRIMARY KEY, sender_tag TEXT NOT NULL, received INTEGER NOT NULL, sealed BLOB NOT NULL
  ) STRICT;
  CREATE INDEX IF NOT EXISTS inbox_sender_order ON inbox(sender_tag, received DESC)`);
  try { bindStore(db, key, numberId, 'inbox'); }
  catch (error) { db.close(); throw error; }
  const put = db.prepare('INSERT OR IGNORE INTO inbox VALUES (?, ?, ?, ?)');
  const latest = db.prepare('SELECT fingerprint, sealed FROM inbox WHERE sender_tag = ? ORDER BY received DESC, rowid DESC LIMIT 1001');
  const transaction = db.prepare('BEGIN IMMEDIATE');

  function fingerprint(messageId) {
    return createHmac('sha256', key).update('eagle-whatsapp-inbox-id\0').update(messageId).digest('hex');
  }

  function senderTag(from) {
    return createHmac('sha256', key).update('eagle-whatsapp-inbox-sender\0').update(from).digest('hex');
  }

  function seal(record, id) {
    const iv = randomBytes(12);
    const cipher = createCipheriv('aes-256-gcm', key, iv);
    cipher.setAAD(Buffer.from(id));
    const encrypted = Buffer.concat([cipher.update(JSON.stringify(record), 'utf8'), cipher.final()]);
    return Buffer.concat([iv, cipher.getAuthTag(), encrypted]);
  }

  function unseal(row) {
    const bytes = Buffer.from(row.sealed);
    const cipher = createDecipheriv('aes-256-gcm', key, bytes.subarray(0, 12));
    cipher.setAAD(Buffer.from(row.fingerprint));
    cipher.setAuthTag(bytes.subarray(12, 28));
    return JSON.parse(Buffer.concat([cipher.update(bytes.subarray(28)), cipher.final()]).toString('utf8'));
  }

  return {
    store(records) {
      transaction.run();
      try {
        for (const record of records) {
          const id = fingerprint(record.id);
          put.run(id, senderTag(record.from), record.timestamp, seal(record, id));
        }
        db.exec('COMMIT');
      } catch (error) {
        db.exec('ROLLBACK');
        throw error;
      }
    },
    searchPage({ from, query = '', limit = 30 }) {
      if (!/^\d{5,20}$/.test(from ?? '') || !Number.isInteger(limit) || limit < 1 || limit > 100 ||
          typeof query !== 'string' || query.length > 200) throw new Error('Invalid conversation search');
      const normalizedQuery = query.normalize('NFKC').toLowerCase();
      const found = [];
      let scanned = 0;
      for (const row of latest.iterate(senderTag(from))) {
        if (++scanned > 1000) return { messages: found, more: true };
        const item = unseal(row);
        if (item.from === from && item.body.normalize('NFKC').toLowerCase().includes(normalizedQuery)) found.push(item);
        if (found.length > limit) return { messages: found.slice(0, limit), more: true };
      }
      return { messages: found, more: false };
    },
    search(args) { return this.searchPage(args).messages; },
    close() { db.close(); },
  };
}

import { createHmac, timingSafeEqual } from 'node:crypto';

// An incorrect key or number must not look like an empty store. Do not assign historical data to a guessed account.
export function bindStore(db, key, numberId, kind) {
  if (!Buffer.isBuffer(key) || key.length !== 32 || !/^\d{5,30}$/.test(numberId ?? '') ||
      !['inbox', 'outbox'].includes(kind)) throw new Error('Invalid store binding configuration');
  const proof = createHmac('sha256', key).update(JSON.stringify(['eagle-whatsapp-store-v1', kind, numberId])).digest();
  db.exec('BEGIN IMMEDIATE');
  try {
    db.exec('CREATE TABLE IF NOT EXISTS whatsapp_store_binding (id INTEGER PRIMARY KEY CHECK(id = 1), proof BLOB NOT NULL) STRICT');
    const existing = db.prepare('SELECT proof FROM whatsapp_store_binding WHERE id = 1').get();
    if (existing) {
      const saved = Buffer.from(existing.proof);
      if (saved.length !== proof.length || !timingSafeEqual(saved, proof)) throw new Error('Store binding mismatch');
    } else {
      const nonempty = kind === 'inbox'
        ? db.prepare('SELECT 1 FROM inbox LIMIT 1').get()
        : db.prepare('SELECT 1 FROM dispatches UNION ALL SELECT 1 FROM delivery LIMIT 1').get();
      if (nonempty) throw new Error('Unbound legacy store; owner-verified migration required');
      db.prepare('INSERT INTO whatsapp_store_binding VALUES (1, ?)').run(proof);
    }
    db.exec('COMMIT');
  } catch (error) {
    db.exec('ROLLBACK');
    throw error;
  }
}

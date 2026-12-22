import { createPublicKey, verify } from 'node:crypto';

const MAX_AGE_MS = 120_000;
const CLOCK_SKEW_MS = 15_000;
const fields = (number, draft, issuedAt, nonce) =>
  ['eagle-wa-owner-v1', number, draft.origin, draft.id, draft.recipient, draft.anchor, draft.text, String(issuedAt), nonce];

// UTF-16 length prefixes define the same unambiguous field sequence in Java/Kotlin and JS.
// Reject malformed Unicode before encoding; never sign or verify replacement characters silently.
export function approvalBytes(number, draft, issuedAt, nonce) {
  const values = fields(number, draft, issuedAt, nonce);
  if (!values.every(value => typeof value === 'string' && value.isWellFormed())) throw new Error('Invalid proof fields');
  return Buffer.from(values.map(value => value.length + ':' + value).join(''), 'utf8');
}

export function createOwnerConfirmation({ publicKey, numberId, origin, now = Date.now }) {
  const address = new URL(origin);
  if (address.protocol !== 'https:' || address.origin !== origin || address.username || address.password ||
      !/^\d{5,30}$/.test(numberId ?? '') || !/^[A-Za-z0-9+/]+={0,2}$/.test(publicKey ?? '')) {
    throw new Error('Explicit owner approval configuration required');
  }
  const key = createPublicKey({ key: Buffer.from(publicKey, 'base64'), type: 'spki', format: 'der' });
  if (key.asymmetricKeyType !== 'ec' || !['prime256v1', 'secp256r1'].includes(key.asymmetricKeyDetails?.namedCurve)) {
    throw new Error('Owner approval requires a P-256 public key');
  }
  return async (draft, proof) => {
    if (draft.origin !== origin || !proof || !Number.isSafeInteger(proof.issuedAt) ||
        typeof proof.nonce !== 'string' || !/^[a-zA-Z0-9_-]{16,100}$/.test(proof.nonce) ||
        typeof proof.signature !== 'string' || !/^[A-Za-z0-9_-]{50,120}$/.test(proof.signature)) return false;
    const age = now() - proof.issuedAt;
    if (age < -CLOCK_SKEW_MS || age > MAX_AGE_MS) return false;
    try {
      return verify('sha256', approvalBytes(numberId, draft, proof.issuedAt, proof.nonce), key,
        Buffer.from(proof.signature, 'base64url'));
    } catch { return false; }
  };
}

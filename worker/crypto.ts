// Runtime-neutral Web Crypto: no Node/Cloudflare dependency or key material.
const encoder = new TextEncoder();
const bytes = (s: string) => encoder.encode(s);
const decode = new TextDecoder('utf-8', {fatal:true});
const hex = (input: Uint8Array | ArrayBuffer) => [...new Uint8Array(input)].map(n => n.toString(16).padStart(2,'0')).join('');
function fromHex(s: unknown): Uint8Array<ArrayBuffer> {
  if (typeof s !== 'string' || s.length % 2 || !/^[0-9a-f]*$/.test(s)) throw new Error('Invalid encoding');
  const data = new Uint8Array(s.length / 2);
  for (let i=0; i<data.length; i++) data[i]=parseInt(s.slice(i*2,i*2+2),16);
  return data;
}
async function hmac(key: Uint8Array) {
  return crypto.subtle.importKey('raw', new Uint8Array(key), {name:'HMAC', hash:'SHA-256'}, false, ['sign','verify']);
}
export async function signHex(key: Uint8Array, data: Uint8Array): Promise<string> {
  return hex(await crypto.subtle.sign('HMAC',await hmac(key),new Uint8Array(data)));
}
export async function verifyHex(key: Uint8Array, data: Uint8Array, signature: unknown): Promise<boolean> {
  return typeof signature === 'string' && /^[0-9a-f]{64}$/.test(signature)
    && crypto.subtle.verify('HMAC',await hmac(key),fromHex(signature),new Uint8Array(data));
}
export async function matchToken(key: Uint8Array, expected: string, received: string): Promise<boolean> {
  return verifyHex(key,bytes(received),await signHex(key,bytes(expected)));
}
function canonical(value: unknown): string {
  if (Array.isArray(value)) return '[' + value.map(canonical).join(',') + ']';
  if (value !== null && typeof value === 'object') {
    const obj = value as Record<string,unknown>;
    return '{' + Object.keys(obj).sort().map(k => JSON.stringify(k) + ':' + canonical(obj[k])).join(',') + '}';
  }
  return JSON.stringify(value);
}
function snapshotBytes(tenant: string, snapshot: unknown) {
  return bytes(canonical(['eagle-business-v1','snapshot',tenant,snapshot]));
}
export async function signSnapshot(key: Uint8Array, tenant: string, snapshot: unknown) {
  return signHex(key,snapshotBytes(tenant,snapshot));
}
export async function checkSnapshot(key: Uint8Array, tenant: string, snapshot: unknown, signature: unknown) {
  return verifyHex(key,snapshotBytes(tenant,snapshot),signature);
}

function context(tenant: string, purpose: string) {
  return bytes(canonical(['eagle-business-v1',tenant,purpose]));
}
async function aes(key: Uint8Array, tenant: string) {
  if (key.length !== 32) throw new Error('Invalid business key');
  const seed = await crypto.subtle.importKey('raw',new Uint8Array(key),'HKDF',false,['deriveKey']);
  return crypto.subtle.deriveKey({name:'HKDF',hash:'SHA-256',salt:bytes('eagle-business-v1'),info:context(tenant,'encryption')},
    seed,{name:'AES-GCM',length:256},false,['encrypt','decrypt']);
}
export async function seal(key: Uint8Array, tenant: string, purpose: string, payload: unknown): Promise<string> {
  const iv = crypto.getRandomValues(new Uint8Array(12));
  const ciphertext = await crypto.subtle.encrypt({name:'AES-GCM',iv,additionalData:context(tenant,purpose)},
    await aes(key,tenant),bytes(JSON.stringify(payload)));
  return JSON.stringify({v:1,iv:hex(iv),data:hex(ciphertext)});
}
export async function open(key: Uint8Array, tenant: string, purpose: string, payload: string): Promise<unknown> {
  const envelope = JSON.parse(payload);
  if (envelope?.v !== 1 || typeof envelope?.iv !== 'string' || envelope.iv.length !== 24
    || typeof envelope?.data !== 'string' || envelope.data.length < 32)
    throw new Error('Invalid envelope');
  const clear = await crypto.subtle.decrypt({name:'AES-GCM',iv:fromHex(envelope.iv),additionalData:context(tenant,purpose)},
    await aes(key,tenant),fromHex(envelope.data));
  return JSON.parse(decode.decode(clear));
}

// Boundary checks: never infer account, routing, authority, or a price from customer prose.
export class Rejected extends Error {
  readonly status: number;
  constructor(status: number) { super('Request rejected'); this.status=status; }
}
export const reject = (status: number): never => { throw new Rejected(status); };
export const object = (x: unknown): Record<string,any> => {
  if (x === null || typeof x !== 'object' || Array.isArray(x)) return reject(400);
  return x as Record<string,any>;
};
export const list = (x: unknown, max: number): unknown[] => {
  if (!Array.isArray(x) || x.length > max) return reject(400);
  return x;
};
export const safeId = (s: unknown): s is string => typeof s === 'string' && /^[A-Za-z0-9_+=./:-]{1,200}$/.test(s);
export const numberId = (s: unknown): s is string => typeof s === 'string' && /^[0-9]{1,32}$/.test(s);
export const tenantId = (s: unknown): s is string => typeof s === 'string' && /^[A-Za-z0-9_-]{1,64}$/.test(s);
export const text = (s: unknown, max: number): s is string => typeof s === 'string' && s.length <= max && s.trim().length > 0;
export const count = (x: unknown): x is number => typeof x === 'number' && Number.isSafeInteger(x) && x >= 0;
export type Incoming = {tenant:string; number:string; sender:string; id:string; body?:string; sku?:string};
export function incoming(payload: unknown, routing: ReadonlyMap<string,string>): Incoming[] {
  const p = object(payload);
  if (p.object !== 'whatsapp_business_account') return reject(400);
  const items: Incoming[] = [];
  for (const e of list(p.entry,25)) for (const c of list(object(e).changes,25)) {
    const row = object(c), v = object(row.value);
    if (row.field !== 'messages' || v.messaging_product !== 'whatsapp') return reject(400);
    const number = object(v.metadata).phone_number_id;
    const tenant = numberId(number) ? routing.get(number) : undefined;
    if (!tenant) return reject(403);
    // Status-only notifications need no side effect. Delivery confirmation is deliberately outside this PoC.
    for (const r of list(v.messages ?? [],25)) {
      const m = object(r);
      if (!numberId(m.from) || !safeId(m.id) || items.length >= 50) return reject(400);
      const body = m.type==='text' && text(m.text?.body,4096) ? m.text.body as string : undefined;
      const button = m.type==='interactive' && m.interactive?.type==='button_reply' ? m.interactive?.button_reply?.id : null;
      const sku = typeof button==='string' ? /^price:([A-Za-z0-9_-]{1,80})$/.exec(button)?.[1] : undefined;
      items.push({tenant,number,sender:m.from,id:m.id,body,sku});
    }
  }
  return items;
}
export type Product = {sku:string; label:string; currency:string; minor:number};
export type Snapshot = {revision:number;paused:boolean;priceReplies:boolean;products:Product[]};
export function parseSnapshot(payload: unknown): Snapshot {
  const p = object(payload);
  if (Object.keys(p).length!==4 || !count(p.revision) || p.revision===0 || typeof p.paused!=='boolean' || typeof p.priceReplies!=='boolean')
    return reject(400);
  const seen=new Set();
  const products=list(p.products,512).map(raw=>{
    const item=object(raw);
    const {sku,label,currency,minor}=item;
    if (Object.keys(item).length!==4 || typeof sku!=='string' || !/^[A-Za-z0-9_-]{1,80}$/.test(sku) || seen.has(sku) ||
      !text(label,120) || /[\p{Cc}\p{Cf}]/u.test(label) || !count(minor) || minor>1e12 ||
      typeof currency!=='string' || !/^[A-Z]{3}$/.test(currency)) return reject(400);
    if (!(currency in currencyDigits)) return reject(400);
    seen.add(sku);
    return {sku,label,currency,minor};
  });
  return {revision:p.revision,paused:p.paused,priceReplies:p.priceReplies,products};
}
// Explicit supported retail currencies and ISO 4217 fractional digits. Unsupported currencies are rejected, not guessed.
const currencyDigits: Record<string,number> = {USD:2,EUR:2,LBP:2,GBP:2,AED:2,SAR:2,JPY:0,KWD:3};
export function quote(p: Product): string {
  const digits=currencyDigits[p.currency], divisor=10**digits;
  const amount=String(Math.floor(p.minor/divisor)) + (digits ? '.'+String(p.minor%divisor).padStart(digits,'0') : '');
  return p.label + ': ' + amount + ' ' + p.currency;
}

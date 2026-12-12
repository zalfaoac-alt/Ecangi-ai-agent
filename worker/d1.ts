import type {Store} from './business.ts';
import {count,tenantId} from './protocol.ts';

interface D1 {
  prepare(sql:string): {bind(...args:(string|number)[]):{
    first():Promise<Record<string,unknown>|null>;
    run():Promise<{success:boolean;meta:{changes:number}}>;
  }};
}

// The store never receives a plaintext state. Conditional SQL serializes writers across instances.
export class D1BusinessStore implements Store {
  private readonly db:D1;
  constructor(db:D1) {this.db=db;}
  async read(tenant:string):Promise<{version:number;sealed:string}|undefined> {
    if (!tenantId(tenant)) throw new Error('Invalid tenant');
    const row=await this.db.prepare('SELECT version, sealed FROM eagle_business_state WHERE tenant=?').bind(tenant).first();
    if (!row) return undefined;
    if (!count(row.version) || row.version===0 || typeof row.sealed!=='string') throw new Error('Invalid stored row');
    return {version:row.version,sealed:row.sealed};
  }
  async compareAndSet(tenant:string,expectedVersion:number,sealed:string):Promise<boolean> {
    if (!tenantId(tenant) || !count(expectedVersion) || expectedVersion===Number.MAX_SAFE_INTEGER)
      throw new Error('Invalid update');
    const query=expectedVersion===0 ?
      this.db.prepare('INSERT INTO eagle_business_state (tenant, version, sealed) VALUES (?,1,?) ON CONFLICT(tenant) DO NOTHING')
        .bind(tenant,sealed) :
      this.db.prepare('UPDATE eagle_business_state SET version=version+1, sealed=? WHERE tenant=? AND version=?')
        .bind(sealed,tenant,expectedVersion);
    const result=await query.run();
    if (!result.success || (result.meta.changes!==0 && result.meta.changes!==1)) throw new Error('Update not confirmed');
    return result.meta.changes===1;
  }
}

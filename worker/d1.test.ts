import test from 'node:test';
import assert from 'node:assert/strict';
import {DatabaseSync} from 'node:sqlite';
import {readFileSync} from 'node:fs';
import {mkdtempSync, rmSync} from 'node:fs';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {D1BusinessStore} from './d1.ts';
import {open, seal} from './crypto.ts';

test('D1 SQL uses tenant-scoped durable CAS, retaining only ciphertext through reopen', async () => {
  const dir=mkdtempSync(join(tmpdir(),'eagle-offline-d1-')), path=join(dir,'db');
  const setup=readFileSync(new URL('./schema.sql',import.meta.url),'utf-8');
  const db = new DatabaseSync(path);
  let restarted:DatabaseSync|undefined;
  const driver = (sqlite:DatabaseSync) => ({prepare(sql:string) {
    return {bind(...args:(string|number)[]) {return {
      first:async()=>sqlite.prepare(sql).get(...args) ?? null,
      run:async()=>({success:true,meta:{changes:Number(sqlite.prepare(sql).run(...args).changes)}}),
    };}};
  }});
  const key=new Uint8Array(32).fill(18);
  const encrypted=await seal(key,'tenant-a','database',{customerText:'plaintext must remain private'});
  try {
    db.exec(setup);
    const store=new D1BusinessStore(driver(db));
    assert.deepEqual(await Promise.all([store.compareAndSet('tenant-a',0,encrypted),store.compareAndSet('tenant-a',0,encrypted)]),[true,false]);
    assert.equal(await store.compareAndSet('tenant-a',0,'incorrect stale update'),false);
    assert.equal(await store.read('tenant-b'),undefined);
    assert.doesNotMatch(readFileSync(path).toString(),/plaintext must remain private/);
    restarted=new DatabaseSync(path);
    const second=new D1BusinessStore(driver(restarted));
    const saved=await second.read('tenant-a');
    assert.equal(saved?.version,1);
    assert.deepEqual(await open(key,'tenant-a','database',saved!.sealed),{customerText:'plaintext must remain private'});
    assert.equal(await second.compareAndSet('tenant-a',1,encrypted),true);
    assert.equal((await store.read('tenant-a'))?.version,2);
    await assert.rejects(open(key,'tenant-b','database',saved!.sealed));
    await assert.rejects(open(key,'tenant-a','request',saved!.sealed));
  } finally {
    restarted?.close(); db.close(); rmSync(dir,{recursive:true,force:true});
  }
});

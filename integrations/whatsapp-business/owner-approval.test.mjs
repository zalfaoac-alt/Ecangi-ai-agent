import { test } from 'node:test';
import assert from 'node:assert/strict';
import { generateKeyPairSync, sign, createHash, randomBytes } from 'node:crypto';
import { approvalBytes, createOwnerConfirmation } from './owner-approval.mjs';
import { createSender } from './sender.mjs';
import { createServer } from 'node:http';
import { ownerRoutes } from './owner-routes.mjs';

const now=1730000000000, numberId='1234567890', origin='https://owner.example';
const draft={id:'synthetic-draft-0001',recipient:'96170000123',anchor:'wamid.test',text:'نص / é 😀',origin};
const nonce='synthetic-nonce-123456';
const keys=generateKeyPairSync('ec',{namedCurve:'prime256v1'});
const publicKey=keys.publicKey.export({type:'spki',format:'der'}).toString('base64');
const proof=(value=draft,issuedAt=now) => ({issuedAt,nonce,
  signature:sign('sha256',approvalBytes(numberId,value,issuedAt,nonce),keys.privateKey).toString('base64url')});
const confirmer=()=>createOwnerConfirmation({publicKey,numberId,origin,now:()=>now});

test('real ECDSA verifies only exact fields, approved origin and bounded time', async () => {
  const confirm=confirmer();
  assert.equal(await confirm(draft,proof()),true);
  for(const altered of [{...draft,text:'changed'},{...draft,recipient:'96170000124'},
    {...draft,anchor:'other'},{...draft,id:'synthetic-draft-0002'},{...draft,origin:'https://other.example'}]) {
    assert.equal(await confirm(altered,proof()),false);
  }
  assert.equal(await confirm(draft,proof(draft,now-120001)),false);
  assert.equal(await confirm(draft,null),false);
  assert.equal(await confirm(draft,{...proof(),nonce:'different-nonce-1234'}),false);
  assert.throws(()=>approvalBytes(numberId,{...draft,text:'\ud800'},now,nonce),/Invalid proof/);
  const digest=createHash('sha256').update(approvalBytes(numberId,draft,now,nonce)).digest('hex');
  assert.equal(digest,'335517507cc263faa9d702c7106d5aa1d8579c5091b27d98dc725ddc27f81e17');
});

test('privileged bearer path without proof cannot dispatch; exact signed proof dispatches only once', async t => {
  let calls=0;
  const sender=createSender({file:':memory:',key:randomBytes(32),token:'fixture',numberId,version:'v99.0',
    inbox:{search:()=>[{id:draft.anchor,timestamp:now/1000}]},confirm:confirmer(),now:()=>now,
    request:async()=>{calls++;return Response.json({messages:[{id:'wamid.mock'}]});}});
  t.after(()=>sender.close());
  assert.equal((await sender.send(draft)).status,'denied');
  assert.equal((await sender.send({...draft,text:'changed',approval:proof()})).status,'denied');
  assert.equal(calls,0);
  assert.equal((await sender.send({...draft,approval:proof()})).status,'accepted');
  assert.equal((await sender.send({...draft,approval:proof()})).status,'already_accepted');
  assert.equal(calls,1);
});


test('authenticated HTTP request still needs a verified proof of the exact approved draft', async t => {
  let calls = 0;
  const sender = createSender({file:':memory:',key:randomBytes(32),token:'fixture',numberId,version:'v99.0',
    inbox:{search:()=>[{id:draft.anchor,timestamp:now/1000}]},confirm:confirmer(),now:()=>now,
    request:async()=>{calls++;return Response.json({messages:[{id:'wamid.http-proof'}]});}});
  const readToken='synthetic-read-token-whatsapp-123456';
  const sendToken='synthetic-send-token-whatsapp-123456';
  const owner=ownerRoutes({inbox:{},sender,readToken,sendToken,numberId});
  const server=createServer((req,res)=>owner(req,res,req.url));
  await new Promise(resolve=>server.listen(0,'127.0.0.1',resolve));
  t.after(()=>new Promise(resolve=>server.close(()=>{sender.close();resolve();})));
  const post=(token,body)=>fetch('http://127.0.0.1:'+server.address().port+'/eagle/whatsapp/send',
    {method:'POST',headers:{Authorization:'Bearer '+token},body:JSON.stringify(body)});
  assert.equal((await post(readToken,{...draft,approval:proof()})).status,403);
  assert.equal((await (await post(sendToken,draft)).json()).status,'denied');
  assert.equal((await (await post(sendToken,{...draft,approval:proof()})).json()).status,'accepted');
  assert.equal((await (await post(sendToken,{...draft,approval:proof()})).json()).status,'already_accepted');
  assert.equal(calls,1);
});

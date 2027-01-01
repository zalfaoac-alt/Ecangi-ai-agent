import { createServer } from 'node:http';
import { createHmac, timingSafeEqual } from 'node:crypto';
import { pathToFileURL } from 'node:url';
import { openInbox } from './inbox.mjs';
import { ownerRoutes } from './owner-routes.mjs';
import { createSender } from './sender.mjs';
import { createOwnerConfirmation } from './owner-approval.mjs';

const maxBody = 256 * 1024;

function equalText(left, right) {
  const a = Buffer.from(left ?? '');
  const b = Buffer.from(right);
  return a.length === b.length && timingSafeEqual(a, b);
}

function whatsappEvents(payload, numberId) {
  const records = [];
  const receipts = [];
  if (payload?.object !== 'whatsapp_business_account') return { records, receipts };
  for (const entry of payload.entry ?? []) {
    for (const change of entry.changes ?? []) {
      const value = change.value;
      if (change.field !== 'messages' || value?.messaging_product !== 'whatsapp' ||
          value.metadata?.phone_number_id !== numberId) continue;
      for (const message of value.messages ?? []) {
        if (message.type !== 'text' || typeof message.id !== 'string' || !message.id || message.id.length > 512 ||
            typeof message.from !== 'string' || !/^\d{5,20}$/.test(message.from) || !/^\d{1,12}$/.test(message.timestamp ?? '') ||
            typeof message.text?.body !== 'string' || message.text.body.length > 4096) continue;
        records.push({ id: message.id, from: message.from, timestamp: Number(message.timestamp), body: message.text.body });
      }
      for (const receipt of value.statuses ?? []) if (receipt && typeof receipt === 'object') receipts.push(receipt);
    }
  }
  return { records, receipts };
}

export function createWebhook({ appSecret, verifyToken, numberId, inbox, owner = null, sender = null }) {
  if (!appSecret || !verifyToken || !/^\d{5,30}$/.test(numberId ?? '') || !inbox) {
    throw new Error('Webhook requires explicit Meta configuration and an inbox');
  }
  return createServer(async (request, response) => {
    const url = new URL(request.url, 'http://localhost');
    if (owner && await owner(request, response, url.pathname)) return;
    const finish = (code, body = '') => {
      response.writeHead(code, { 'Content-Type': 'text/plain', 'Cache-Control': 'no-store' });
      response.end(body);
    };
    if (url.pathname !== '/webhooks/whatsapp') return finish(404);
    if (request.method === 'GET') {
      const challenge = url.searchParams.get('hub.challenge') ?? '';
      if (url.searchParams.get('hub.mode') !== 'subscribe' ||
          !equalText(url.searchParams.get('hub.verify_token'), verifyToken) || !/^\d{1,100}$/.test(challenge)) {
        return finish(403);
      }
      return finish(200, challenge);
    }
    if (request.method !== 'POST') return finish(405);
    const signature = request.headers['x-hub-signature-256'];
    if (typeof signature !== 'string' || !/^sha256=[a-f0-9]{64}$/.test(signature)) return finish(401);
    if (Number(request.headers['content-length']) > maxBody) {
      request.resume();
      return finish(413);
    }
    const chunks = [];
    let size = 0;
    try {
      for await (const chunk of request.iterator({ destroyOnReturn: false })) {
        size += chunk.length;
        if (size > maxBody) {
          request.resume();
          return finish(413);
        }
        chunks.push(chunk);
      }
    } catch {
      return finish(400);
    }
    const body = Buffer.concat(chunks);
    const expected = 'sha256=' + createHmac('sha256', appSecret).update(body).digest('hex');
    if (!equalText(signature, expected)) return finish(401);
    let events;
    try {
      events = whatsappEvents(JSON.parse(body.toString('utf8')), numberId);
    } catch {
      return finish(400);
    }
    try {
      if (events.records.length) inbox.store(events.records);
      if (events.receipts.length) sender?.recordReceipts(events.receipts);
      return finish(200);
    } catch {
      return finish(503);
    }
  });
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const { WHATSAPP_INBOX_FILE: path, WHATSAPP_INBOX_KEY: encoded, WHATSAPP_APP_SECRET: appSecret,
    WHATSAPP_VERIFY_TOKEN: verifyToken, WHATSAPP_PHONE_NUMBER_ID: numberId, PORT = '8400' } = process.env;
  if (!path || !/^[a-fA-F0-9]{64}$/.test(encoded ?? '')) throw new Error('Set the inbox file and 32-byte hex key');
  process.umask(0o077);
  const inbox = openInbox(path, Buffer.from(encoded, 'hex'), numberId);
  const { WHATSAPP_EAGLE_READ_TOKEN: readToken, WHATSAPP_EAGLE_SEND_TOKEN: sendToken,
    WHATSAPP_GRAPH_TOKEN: token, WHATSAPP_GRAPH_VERSION: version, WHATSAPP_OUTBOX_FILE: outbox,
    WHATSAPP_EAGLE_APPROVAL_PUBLIC_KEY: approvalPublicKey, WHATSAPP_EAGLE_ORIGIN: origin } = process.env;
  if (sendToken && !outbox) throw new Error('Send requires a durable outbox path');
  // The bearer grant authenticates the caller; the enrolled Eagle key separately proves the exact approved draft.
  const sender = sendToken ? createSender({ file: outbox, key: Buffer.from(encoded, 'hex'),
    token, numberId, version, inbox,
    confirm: createOwnerConfirmation({ publicKey: approvalPublicKey, numberId, origin }) }) : null;
  const owner = ownerRoutes({ inbox, sender, readToken, sendToken, numberId });
  createWebhook({ appSecret, verifyToken, numberId, inbox, owner, sender }).listen(Number(PORT), '127.0.0.1');
}

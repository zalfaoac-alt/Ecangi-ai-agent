import { timingSafeEqual } from 'node:crypto';

const maxBody = 24 * 1024;
function authorized(header, token) {
  if (!token || typeof header !== 'string') return false;
  const got = Buffer.from(header);
  const expected = Buffer.from('Bearer ' + token);
  return got.length === expected.length && timingSafeEqual(got, expected);
}

export function ownerRoutes({ inbox, sender = null, readToken, sendToken, numberId = "" }) {
  for (const token of [readToken, sendToken]) {
    if (token != null && token !== '' && (typeof token !== 'string' || !/^[\x21-\x7e]{32,200}$/.test(token))) throw new Error('Invalid owner token');
  }
  if (sendToken && (!sender || sendToken === readToken)) throw new Error('Send requires a separate grant');
  return async (request, response, path) => {
    const reading = path === '/eagle/whatsapp/search';
    const sending = path === '/eagle/whatsapp/send';
    const checking = path === '/eagle/whatsapp/status';
    if (!reading && !sending && !checking) return false;
    const finish = (code, result) => {
      if (response.destroyed) return;
      response.writeHead(code, { 'Content-Type': 'application/json', 'Cache-Control': 'no-store' });
      response.end(JSON.stringify(result));
    };
    const abort = new AbortController();
    response.on('close', () => abort.abort());
    if (request.method !== 'POST' || !authorized(request.headers.authorization, reading ? readToken : sendToken)) {
      request.resume();
      finish(403, { status: 'denied' });
      return true;
    }
    try {
      const chunks = [];
      let bytes = 0;
      for await (const chunk of request.iterator({ destroyOnReturn: false })) {
        bytes += chunk.length;
        if (bytes > maxBody) {
          request.resume();
          finish(413, { status: 'too_large' });
          return true;
        }
        chunks.push(chunk);
      }
      const data = JSON.parse(Buffer.concat(chunks).toString('utf8'));
      if (!data || typeof data !== 'object' || Array.isArray(data)) {
        finish(400, { status: 'invalid_request' });
        return true;
      }
      if (reading) {
        if (typeof data.from !== 'string' || !/^\d{5,20}$/.test(data.from) || typeof data.query !== 'string' || data.query.length > 200) {
          finish(400, { status: 'invalid_search' });
        } else {
          const args = { from: data.from, query: data.query.trim(), limit: 10 };
          const incoming = inbox.searchPage(args);
          const latestInbound = inbox.search({ from: data.from, limit: 1 })[0];
          const anchor = latestInbound?.id ?? '';
          if (data.conversation !== true) {
            finish(200, { status: 'ok', messages: incoming.messages, anchor });
            return true;
          }
          const outgoing = sender?.history(args) ?? { messages: [], more: false };
          const combined = [...incoming.messages.map(row => ({ ...row, direction: 'inbound' })), ...outgoing.messages]
            .sort((a, b) => b.timestamp - a.timestamp);
          const filtered = args.query.length !== 0;
          const messages = combined.slice(0, 10);
          // A filtered result never establishes the current reply context. Keep the real latest inbound visible
          // even when ten later outbound attempts would otherwise displace it.
          if (!filtered && latestInbound && !messages.some(row => row.direction === 'inbound' && row.id === anchor)) {
            if (messages.length === 10) messages.pop();
            messages.push({ ...latestInbound, direction: 'inbound' });
            messages.sort((a, b) => b.timestamp - a.timestamp);
          }
          finish(200, { status: 'ok', schema: 2, messages, anchor: filtered ? '' : anchor,
            outgoingAvailable: sender != null, businessNumberId: numberId,
            partial: filtered || incoming.more || outgoing.more || combined.length > 10 });
        }
      } else if (checking) {
        finish(200, sender.status(data.id));
      } else {
        finish(200, await sender.send(data, abort.signal));
      }
    } catch (error) {
      finish(error instanceof SyntaxError ? 400 : 503, { status: 'unavailable' });
    }
    return true;
  };
}

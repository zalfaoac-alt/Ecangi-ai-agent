import { createServer } from 'node:http';
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { ownerRoutes } from './owner-routes.mjs';

test('separate owner grants protect inbox searches and dispatch', async t => {
  const read = 'synthetic-read-grant-for-whatsapp';
  const send = 'synthetic-send-grant-for-whatsapp';
  const row = { id: 'test-message', body: 'Only a fixture' };
  const submitted = [];
  const owner = ownerRoutes({ readToken: read, sendToken: send,
    inbox: { search: () => [row] },
    sender: { send: async data => { submitted.push(data); return { status: 'accepted' }; } },
  });
  const server = createServer((req, res) => owner(req, res, req.url));
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  t.after(() => new Promise(resolve => server.close(resolve)));
  const post = (operation, token, body) => fetch('http://127.0.0.1:' + server.address().port + '/eagle/whatsapp/' + operation,
    { method: 'POST', headers: { Authorization: 'Bearer ' + token }, body: JSON.stringify(body) });
  const search = { from: '96170000123', query: '' };
  const draft = { id: 'synthetic-draft-id', recipient: search.from, text: 'exact text' };
  assert.equal((await post('search', send, search)).status, 403);
  assert.equal((await post('send', read, draft)).status, 403);
  assert.deepEqual(await (await post('search', read, search)).json(), { status: 'ok', messages: [row], anchor: row.id });
  assert.deepEqual(await (await post('send', send, draft)).json(), { status: 'accepted' });
  assert.deepEqual(submitted, [draft]);
});

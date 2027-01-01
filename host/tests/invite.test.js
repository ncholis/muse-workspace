// Jalankan dengan node --test host/tests/invite.test.js
const assert = require('node:assert/strict');
const { readFileSync } = require('node:fs');
const { join } = require('node:path');
const test = require('node:test');
const vm = require('node:vm');

const source = readFileSync(join(__dirname, '../src/scripts/invite.js'), 'utf8');

async function read(status, body) {
  const calls = [];
  const context = vm.createContext({
    window: {},
    fetch: async (url, options = {}) => {
      calls.push([options.method ?? 'GET', url]);
      return { status, ok: status === 200, json: async () => body };
    },
  });
  assert.equal(JSON.parse(vm.runInContext(source, context)).pending, true);
  await new Promise(setImmediate);
  const result = JSON.parse(vm.runInContext(source, context));
  assert.deepEqual(calls, [['GET', '/api/hatch/invite']]);
  return result;
}

test('kode undangan dibaca tanpa mengubah apa pun di Muse', async () => {
  const page = { code: 'ABC1DE', share_text: 'Code: ABC1DE', use_count: 2, max_uses: 30, uses_remaining: 28, invite_link: 'https://muse.ai/join' };
  assert.deepEqual(await read(200, page), {
    pending: false, ok: true, loggedIn: true, invite: { code: 'ABC1DE', text: 'Code: ABC1DE', used: 2, max: 30, left: 28 },
  });
});

test('akun tanpa kode dan tanpa batas tetap terbaca', async () => {
  const { invite } = await read(200, { code: null, share_text: null, max_uses: null, use_count: -1 });
  assert.deepEqual(invite, { code: '', text: '', used: null, max: null, left: null });
});

test('hanya 401 yang berarti perlu login', async () => {
  assert.equal((await read(401)).loggedIn, false);
  const refused = await read(403);
  assert.equal(refused.ok, false);
  assert.equal(refused.loggedIn, undefined);
});

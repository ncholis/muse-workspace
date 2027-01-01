// Jalankan dengan node --test host/tests/codes.test.js
const assert = require('node:assert/strict');
const { readFileSync } = require('node:fs');
const { join } = require('node:path');
const test = require('node:test');
const vm = require('node:vm');

const context = vm.createContext({ $: () => ({}) });
vm.runInContext(readFileSync(join(__dirname, '../../web/js/codes.js'), 'utf8'), context);
const call = (expression, value) => JSON.parse(vm.runInContext(`JSON.stringify(${expression}(${JSON.stringify(value)}))`, context));

test('kode dikenali dari daftar, koma, dan teks ajakan utuh', () => {
  const invite = "Check out Muse, your personal AI agent. Redeem my code in Settings within 48 hours of joining.\n\nCode: GHI3JK\nhttps://muse.ai/join";
  assert.deepEqual(call('parseCodes', 'ABC1DE\r\nabc1de\nABC1DE\n\nXYZ9AB, QRS2TU'), { codes: ['ABC1DE', 'abc1de', 'XYZ9AB', 'QRS2TU'], skipped: 0 });
  assert.deepEqual(call('parseCodes', invite), { codes: ['GHI3JK'], skipped: 2 });
  assert.deepEqual(call('parseCodes', ',;'), { codes: [], skipped: 1 });
  assert.deepEqual(call('parseCodes', 'ini bukan kode\n<b>x</b>'), { codes: [], skipped: 2 });
});

test('CSV menjaga tanda kutip dan tidak memuat rumus', () => {
  const csv = call('codesCsv', [{ from: '=HYPERLINK("x")', code: 'ABC1DE', used: 2, max: 30, left: 28 }, { from: 'Daftar saya', code: '-XYZ9' }]);
  assert.equal(csv, '\uFEFFakun,kode,terpakai,maksimal,sisa\r\n"\'=HYPERLINK(""x"")","ABC1DE","2","30","28"\r\n"Daftar saya","\'-XYZ9","","",""\r\n');
});

test('pemakaian menampilkan persentase, reset, dan sisa token', () => {
  const quota = { plan_used_percent: 12, reset_text: 'Weekly limit resets on Jan 5', extra_value: '5% used (2.5B tokens left)' };
  assert.deepEqual(call('usageLines', quota), ['Terpakai 12% · reset Jan 5', 'Sisa 2,5 miliar token tambahan']);
  assert.deepEqual(call('usageLines', { plan_used_percent: null, reset_text: null, extra_value: '5% used' }), ['Tambahan · 5% used']);
  assert.deepEqual(call('usageLines', null), []);
});

test('kode satu akun disalin dari menunya, dan undangan yang habis dijelaskan', async () => {
  const copied = [];
  const toasts = [];
  const replies = { a: { code: 'ABC1DE', left: 28 }, b: { code: '', left: 0 }, c: { code: '', left: null } };
  let calls = 0;
  let refuse = false;
  let dialog = null;
  const page = vm.createContext({
    $: () => ({}), toast: (t) => toasts.push(t), h: (tag, props) => props, ask: (d) => { dialog = d; }, fail: (t) => { throw new Error(t); },
    api: async (method, path) => { calls++; return replies[path.split('/')[2]]; },
    navigator: { clipboard: { writeText: async (t) => { if (refuse) throw new Error('ditolak'); copied.push(t); } } },
  });
  vm.runInContext(readFileSync(join(__dirname, '../../web/js/codes.js'), 'utf8'), page);
  const copy = (id) => vm.runInContext(`copyInvite({ id: '${id}', alias: 'Akun ${id}' })`, page);
  await copy('a');
  await copy('a');
  assert.deepEqual([copied, calls], [['ABC1DE', 'ABC1DE'], 1]);
  await copy('b');
  assert.equal(toasts.at(-1), 'Undangan Akun b sudah habis.');
  await copy('c');
  assert.equal(toasts.at(-1), 'Akun c belum punya kode undangan.');
  refuse = true;
  await copy('a');
  assert.equal(dialog.body[0].textContent, 'ABC1DE');
  refuse = false;
  await dialog.submit();
  assert.equal(copied.length, 3);
});

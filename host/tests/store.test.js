const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

function toko() {
  const nodes = {};
  function element(tag, props, ...children) {
    return {
      tag, children, ...props,
      append(child) { this.children.push(child); },
      prepend(child) { this.children.unshift(child); },
      replaceChildren(...items) { this.children = items; },
      setAttribute(key, value) { this[key] = value; },
      showModal() { this.open = true; },
      close() { this.open = false; },
      click() { this.clicked = true; this.onclick?.(); },
    };
  }
  const web = file => fs.readFileSync(path.resolve(__dirname, '../../web', file), 'utf8');
  for (const [, id] of web('index.html').matchAll(/id="([^"]+)"/g)) nodes[id] = element('div', { value: '' });
  const $ = id => nodes[id];
  const document = { createElementNS: (_, tag) => element(tag), body: { dataset: {} } };
  const go = tab => { document.body.dataset.tab = tab; };
  const app = vm.createContext({ $, document, go, h: element, icon: element });
  vm.runInContext(web('js/explore.js'), app);
  return { $, document, render: app.renderProducts };
}

const prompt = { name: 'Prsocial X', type: 'Prompt', url: 'https://lynk.id/nrcois/abc' };
const skill = { name: 'Menulis', type: 'Skill', description: 'Naskah video', url: 'https://lynk.id/nrcois/def' };

test('Pencarian dan kategori bekerja bersama saat katalog berubah', () => {
  const { $, render } = toko();
  render([prompt, skill]);
  $('store-filter').children[1].click();
  $('store-search').value = ' VIDEO ';
  $('store-search').oninput();
  assert.equal($('store-count').textContent, '0 produk');
  render([skill]);
  assert.equal($('store-count').textContent, '1 produk');
  assert.equal($('store-filter').children[0]['aria-pressed'], 'true');
});

test('Detail hanya menerima tautan produk toko dan menampilkan contoh sebagai teks', () => {
  const { $, render } = toko();
  for (const url of ['https://lynk.id/lain/def', 'https://lynk.id/nrcois/../abc', 'https://lynk.id.example.org/nrcois/abc']) {
    assert.throws(() => render([{ ...prompt, url }]), /Katalog tidak sah/);
  }
  render([{ ...prompt, example: '<contoh>', price: 'Rp9.000' }]);
  $('products').children[0].children[0].click();
  assert.equal($('store-title').textContent, prompt.name);
  const body = $('store-body').children;
  assert.equal(body.find(n => n.tag === 'a').href, prompt.url);
  assert.equal(body.find(n => n.tag === 'strong').textContent, 'Rp9.000');
  assert.equal(body.find(n => n.tag === 'div').children[1].textContent, '<contoh>');
});

test('Impor produk membuka pilihan berkas di koleksi yang sesuai', () => {
  for (const [index, kind] of ['skill', 'prompt'].entries()) {
    const { $, document } = toko();
    $('store-import').click();
    $('store-body').children[1].children[index].click();
    assert.equal(document.body.dataset.tab, 'skills');
    assert.equal($('store-dialog').open, false);
    assert.ok($('import-' + kind).clicked);
  }
});

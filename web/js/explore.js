// --- Muse Store ---

const PRODUCTS = 'https://raw.githubusercontent.com/ncholis/muse-workspace/main/produk.json';
/** Produk dan versi baru diperiksa lagi setelah selang ini. */
const RECHECK_MS = 6 * 60 * 60 * 1000;
let productsAt = 0;
let products = [];
const refreshProducts = $('refresh-products');

const NEW_MS = 14 * 24 * 60 * 60 * 1000;

const isNew = (p) => {
  const age = Date.now() - Date.parse(p.added);
  return age >= 0 && age < NEW_MS;
};

function flame() {
  const ns = 'http://www.w3.org/2000/svg';
  const svg = document.createElementNS(ns, 'svg');
  svg.setAttribute('viewBox', '0 0 120 150');
  svg.setAttribute('aria-hidden', 'true');
  svg.setAttribute('class', 'flame');
  for (const d of [
    'M58 4C66 30 100 48 104 92 107 126 86 150 60 150 32 150 12 128 15 96 17 76 30 66 34 46 42 54 45 62 46 70 58 52 62 28 58 4Z',
    'M62 52C66 72 88 82 88 110 88 134 76 150 59 150 42 150 29 136 30 116 31 102 40 96 42 82 48 88 50 94 51 99 60 88 64 70 62 52Z',
    'M60 98C63 110 74 116 74 130 74 142 68 150 59 150 50 150 44 142 45 132 46 122 56 114 60 98Z',
  ]) {
    const path = document.createElementNS(ns, 'path');
    path.setAttribute('d', d);
    svg.append(path);
  }
  return svg;
}

let storeCategory = 'Semua';

function storeDialog(title, ...body) {
  $('store-title').textContent = title;
  $('store-body').replaceChildren(...body);
  $('store-dialog').showModal();
}

$('store-import').onclick = () => {
  function pick(kind) {
    $('store-dialog').close();
    go('skills');
    $('import-' + kind).click();
  }
  storeDialog('Impor produk',
    h('p', { textContent: 'Pilih tujuan berkas .md atau .txt yang sudah diunduh.' }),
    h('div', { className: 'row' },
      h('button', { textContent: 'Skill', onclick: () => pick('skill') }),
      h('button', { textContent: 'Prompt cepat', onclick: () => pick('prompt') })));
};

function productDetails(p) {
  storeDialog(p.name,
    h('small', { textContent: p.type + ' · ' + (p.platforms || 'Windows dan Android') }),
    h('p', { textContent: p.description }),
    p.example ? h('div', {}, h('b', { textContent: 'Contoh hasil' }), h('p', { textContent: p.example })) : '',
    p.price ? h('strong', { textContent: p.price }) : '',
    h('p', { textContent: 'Periksa harga dan isi produk di Lynk.id sebelum membeli.' }),
    h('a', { className: 'button primary', href: p.url, target: '_blank', rel: 'noopener noreferrer', textContent: 'Lihat di Lynk.id ↗' }));
}

function productCard(p) {
  return h('li', {}, h('button', { onclick: () => productDetails(p) },
    h('span', { className: 'store-icon' }, icon(p.type === 'Prompt' ? 'chat' : 'skills')),
    h('span', { className: 'store-copy' },
      h('strong', { textContent: p.name }),
      h('span', { textContent: p.description }),
      h('small', { textContent: [p.type, isNew(p) && 'Baru', p.price].filter(Boolean).join(' · ') })),
    h('span', { textContent: '›', ariaHidden: 'true' })));
}

function filterProducts() {
  const query = $('store-search').value.trim().toLowerCase();
  const shown = products.filter(p => (storeCategory === 'Semua' || storeCategory === p.type) &&
    [p.name, p.type, p.description].some(text => text.toLowerCase().includes(query)));
  $('store-count').textContent = shown.length + ' produk';
  for (const el of $('store-filter').children) el.setAttribute('aria-pressed', String(el.textContent === storeCategory));
  $('products').replaceChildren(...(shown.length ? shown.map(productCard) : [
    h('li', { className: 'blank', textContent: products.length ? 'Tidak ada produk yang cocok.' : 'Belum ada produk.' }),
  ]));
}
$('store-search').oninput = filterProducts;

function renderProducts(list) {
  if (!Array.isArray(list)) throw new Error('Katalog tidak sah');
  const valid = list.filter(p => typeof p?.name === 'string' && p.name.trim() &&
    typeof p.url === 'string' && /^https:\/\/lynk\.id\/nrcois\/[\w-]+\/?$/.test(p.url));
  if (list.length && !valid.length) throw new Error('Katalog tidak sah');
  products = valid.map(p => ({ ...p, type: String(p.type || '').trim() || 'Produk',
    description: String(p.description || '') })).sort((a, b) => isNew(b) - isNew(a));
  const categories = new Set(['Semua', ...products.map(p => p.type)]);
  if (!categories.has(storeCategory)) storeCategory = 'Semua';
  $('store-filter').replaceChildren(...Array.from(categories, type => h('button', {
    textContent: type, onclick: () => { storeCategory = type; filterProducts(); },
  })));
  $('store-search').disabled = false;
  filterProducts();
}

function markProducts() {
  const fresh = products.filter(isNew).map((p) => p.url);
  if (document.body.dataset.tab === 'store' && fresh.length) localStorage.setItem('produk-dilihat', JSON.stringify(fresh));
  const seen = JSON.parse(localStorage.getItem('produk-dilihat') ?? '[]');
  $('store-new').hidden = fresh.every((url) => seen.includes(url));
}
$('store-new').prepend(flame());

async function loadProducts(manual = false) {
  if (!productsAt && !products.length) {
    try {
      const saved = localStorage.getItem('muse-store');
      if (saved) renderProducts(JSON.parse(saved));
    } catch (_) { /* Abaikan salinan lama yang rusak. */ }
  }
  if (refreshProducts.disabled || (!manual && Date.now() - productsAt < RECHECK_MS)) return;
  const label = refreshProducts.querySelector('span');
  refreshProducts.disabled = true;
  label.textContent = 'Memperbarui…';
  try {
    const res = await fetch(manual ? `${PRODUCTS}?refresh=${Date.now()}` : PRODUCTS,
      { cache: manual ? 'no-store' : 'default', signal: AbortSignal.timeout(12000) });
    if (!res.ok) throw new Error(res.status);
    renderProducts(await res.json());
    productsAt = Date.now();
    try { localStorage.setItem('muse-store', JSON.stringify(products)); }
    catch (_) { /* Katalog bisa dibuka walaupun penyimpanan penuh. */ }
    markProducts();
    if (manual) toast('Katalog sudah diperbarui.');
  } catch (_) {
    if (!productsAt && !products.length) $('store-count').textContent = 'Katalog belum dimuat. Pilih Perbarui katalog untuk mencoba lagi.';
    if (manual) toast('Katalog gagal diperbarui. Coba lagi.');
  } finally {
    refreshProducts.disabled = false;
    label.textContent = 'Perbarui katalog';
  }
}
refreshProducts.onclick = () => loadProducts(true);

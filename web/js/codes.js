// --- Kode undangan dan pemakaian kuota ---

/**
 * Mengambil kode dari teks tempelan: satu kode per baris, dipisah koma, atau teks ajakan Muse utuh.
 * Kalimat biasa dilewati agar kata-katanya tidak dianggap kode.
 */
function parseCodes(text) {
  const codes = new Set();
  let skipped = 0;
  for (const line of text.split(/\r\n?|\n/).map((l) => l.trim()).filter(Boolean)) {
    const label = /\b(?:code|kode)\s*:\s*([A-Za-z0-9_-]+)/i.exec(line)?.[1];
    const words = label ? [label] : line.split(/[,;\s]+/).filter(Boolean);
    const plausible = (w) => /^[A-Za-z0-9_-]{4,200}$/.test(w) && (words.length === 1 || !/[a-z]/.test(w));
    if (words.length && words.every(plausible)) words.forEach((w) => codes.add(w));
    else skipped++;
  }
  return { codes: [...codes], skipped };
}

function codesCsv(rows) {
  // Nama yang diawali tanda rumus diberi petik agar tidak dijalankan oleh aplikasi spreadsheet.
  const cell = (v) => `"${String(v ?? '').replace(/^[=+\-@\t\r]/, "'$&").replace(/"/g, '""')}"`;
  const lines = rows.map((r) => [r.from, r.code, r.used, r.max, r.left].map(cell).join(','));
  // BOM membuat Excel membaca nama akun sebagai UTF-8.
  return '\uFEFF' + ['akun,kode,terpakai,maksimal,sisa', ...lines].join('\r\n') + '\r\n';
}

/** Pemakaian kuota dalam kalimat pendek. Muse hanya memberi jumlah token untuk kuota tambahan. */
function usageLines(q) {
  if (!q) return [];
  const reset = /resets? on (.+)$/i.exec(q.reset_text ?? '')?.[1];
  const plan = [q.plan_used_percent === null ? '' : `Terpakai ${q.plan_used_percent}%`, reset ? `reset ${reset}` : q.reset_text].filter(Boolean).join(' · ');
  const [, amount, unit] = /\(([\d.,]+)\s*([KMBT]?) tokens left\)/i.exec(q.extra_value ?? '') ?? [];
  const units = { K: ' ribu', M: ' juta', B: ' miliar', T: ' triliun' };
  const extra = amount ? `Sisa ${amount.replace('.', ',')}${units[unit.toUpperCase()] ?? ''} token tambahan` : q.extra_value && `Tambahan · ${q.extra_value}`;
  return [plan, extra].filter(Boolean);
}

/** Kode tiap akun yang sudah diambil sejak halaman dibuka. Kuncinya ID akun. */
const invites = new Map();

/** Menyalin kode satu akun langsung dari menunya. */
async function copyInvite(a) {
  if (!invites.get(a.id)?.code) {
    toast(`Mengambil kode ${a.alias}…`);
    invites.set(a.id, await api('GET', `/accounts/${a.id}/invite`));
  }
  const { code, left } = invites.get(a.id);
  if (!code) return toast(left === 0 ? `Undangan ${a.alias} sudah habis.` : `${a.alias} belum punya kode undangan.`);
  try {
    await navigator.clipboard.writeText(code);
    toast(`Kode ${a.alias} tersalin: ${code}`);
  } catch (_) {
    // Browser bisa menolak bila pengambilan kodenya terlalu lama sejak diklik, jadi pemilik mengklik sekali lagi.
    ask({
      title: `Kode undangan ${a.alias}`, ok: 'Salin', body: [h('p', { textContent: code })],
      submit: async () => {
        try { await navigator.clipboard.writeText(code); } catch (_) { fail('Browser menolak menyalin. Pilih kodenya, lalu salin sendiri.'); }
        toast('Kode tersalin.');
      },
    });
  }
}

function openCodes() {
  const picked = new Set();
  const list = h('ul', { className: 'codes' });
  const status = h('p', { role: 'status' });
  const paste = field('Tambah kode sendiri', { placeholder: 'Satu kode per baris, atau tempel teks ajakan Muse', rows: 3 }, 'textarea');
  const file = h('input', { type: 'file', accept: '.txt', hidden: true });

  const rows = () => {
    const mine = state.accounts.filter((a) => invites.get(a.id)?.code).map((a) => ({ ...invites.get(a.id), from: a.alias }));
    const known = new Set(mine.map((r) => r.code));
    return [...mine, ...state.codes.filter((code) => !known.has(code)).map((code) => ({ code, from: 'Daftar saya', own: true }))];
  };
  const chosen = () => {
    const found = rows().filter((r) => picked.has(r.code));
    if (!found.length) fail('Centang dulu kode yang mau dipakai.');
    return found;
  };
  const note = (r) => [r.from, r.left === 0 ? 'habis' : Number.isInteger(r.used) ? `terpakai ${r.used}${r.max ? ` dari ${r.max}` : ''}` : ''].filter(Boolean).join(' · ');
  const draw = () => {
    const all = rows();
    list.replaceChildren(...(all.length ? all.map((r) => h('li', {},
      h('label', { className: 'check' },
        h('input', { type: 'checkbox', checked: picked.has(r.code), onchange: (e) => { if (e.target.checked) picked.add(r.code); else picked.delete(r.code); } }),
        h('span', {}, h('b', { textContent: r.code }), h('span', { className: 'meta', textContent: note(r) }))),
      r.own ? h('button', { type: 'button', className: 'bare', ariaLabel: `Hapus ${r.code} dari daftar`, onclick: () => attempt(() => save(state.codes.filter((c) => c !== r.code))) }, icon('close')) : null))
      : [h('li', { className: 'blank', textContent: 'Belum ada kode. Ambil dari akun Muse, atau tambahkan sendiri.' })]));
  };
  /** Galat di dalam dialog tampil di dialognya, karena pemberitahuan biasa tertutup di belakangnya. */
  const attempt = async (action) => {
    $('dialog-error').textContent = '';
    try { await action(); } catch (e) { $('dialog-error').textContent = e.text ?? message(e); }
  };
  const save = async (codes) => {
    state.codes = (await api('PUT', '/codes', { codes })).codes;
    draw();
  };
  const copy = async (text) => {
    try { await navigator.clipboard.writeText(text); } catch (_) { fail('Browser menolak menyalin. Izinkan akses papan klip, lalu coba lagi.'); }
  };
  const add = async (text) => {
    const { codes, skipped } = parseCodes(text);
    if (!codes.length) fail('Tidak ada kode yang dikenali.');
    await save([...new Set([...state.codes, ...codes])]);
    codes.forEach((code) => picked.add(code));
    draw();
    status.textContent = `${codes.length} kode ditambahkan.${skipped ? ` ${skipped} baris dilewati karena bukan kode.` : ''}`;
  };
  const fetchAll = h('button', { type: 'button', textContent: 'Ambil dari semua akun', onclick: () => attempt(async () => {
    const ready = state.accounts.filter((a) => a.logged_in);
    if (!ready.length) fail('Belum ada akun yang login.');
    const failed = [];
    const empty = [];
    const spent = [];
    fetchAll.disabled = true;
    try {
      for (const [i, a] of ready.entries()) {
        if (!list.isConnected || !$('dialog').open) return;
        status.textContent = `Membaca ${a.alias}, ${i + 1} dari ${ready.length}…`;
        try {
          const found = await api('GET', `/accounts/${a.id}/invite`);
          invites.set(a.id, found);
          // Muse menyembunyikan kode yang jatahnya habis.
          if (!found.code) (found.left === 0 ? spent : empty).push(a.alias);
          else if (found.left !== 0) picked.add(found.code);
        } catch (e) {
          if (e.code === 'putus' || e.code === 'belum_terhubung') throw e;
          failed.push(a.alias);
        }
        draw();
      }
      status.textContent = [`${ready.length - failed.length} dari ${ready.length} akun terbaca.`,
        failed.length && `Gagal: ${failed.join(', ')}.`, spent.length && `Undangan habis: ${spent.join(', ')}.`,
        empty.length && `Belum punya kode: ${empty.join(', ')}.`].filter(Boolean).join(' ');
    } finally { fetchAll.disabled = false; }
  }) });
  file.onchange = () => attempt(async () => {
    const [chosenFile] = file.files;
    file.value = '';
    if (!chosenFile) return;
    if (chosenFile.size > 256 * 1024) fail('Ukuran berkas maksimal 256 KB.');
    await add(await chosenFile.text());
  });

  ask({
    title: 'Kode undangan', ok: 'Salin kode',
    body: [
      h('p', { textContent: 'Bagikan kode ke teman yang baru bergabung. Penukarannya dilakukan sendiri di Muse.' }),
      h('div', { className: 'row' }, fetchAll), status, list,
      ...paste.nodes, file,
      h('div', { className: 'row' },
        h('button', { type: 'button', textContent: 'Tambahkan', onclick: () => attempt(async () => { await add(paste.input.value); paste.input.value = ''; }) }),
        h('button', { type: 'button', textContent: 'Impor .txt', onclick: () => file.click() })),
      h('div', { className: 'row' },
        h('button', { type: 'button', textContent: 'Salin ajakan', onclick: () => attempt(async () => {
          const texts = chosen().map((r) => r.text || r.code);
          await copy(texts.join('\n\n'));
          status.textContent = `${texts.length} ajakan tersalin.`;
        }) }),
        h('button', { type: 'button', textContent: 'Ekspor CSV', onclick: () => attempt(() => {
          const found = chosen();
          const link = h('a', { href: URL.createObjectURL(new Blob([codesCsv(found)], { type: 'text/csv' })), download: 'kode-undangan.csv' });
          link.click();
          setTimeout(() => URL.revokeObjectURL(link.href), 60000);
          status.textContent = `${found.length} kode diekspor.`;
        }) })),
    ],
    submit: async () => {
      const codes = chosen().map((r) => r.code);
      await copy(codes.join('\n'));
      toast(`${codes.length} kode tersalin.`);
    },
  });
  draw();
}
$('codes').onclick = $('board-codes').onclick = openCodes;

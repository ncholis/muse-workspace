// Membaca kode undangan milik akun. Panggilan pertama memulai pembacaan; panggil lagi sampai `pending` bernilai false.
// Hanya GET: POST ke alamat yang sama membuat kode baru.
(() => {
  const st = (window.__mwInvite ||= { running: false, result: null });
  if (st.result) {
    const done = st.result;
    st.result = null;
    return JSON.stringify(done);
  }
  if (st.running) return JSON.stringify({ ok: true, pending: true });
  st.running = true;
  const count = (n) => (Number.isInteger(n) && n >= 0 ? n : null);
  const text = (v) => (typeof v === 'string' ? v.trim() : '');
  (async () => {
    const res = await fetch('/api/hatch/invite', { credentials: 'include', cache: 'no-store' });
    if (res.status === 401) return { ok: true, loggedIn: false };
    if (!res.ok) return { ok: false, error: `undangan ${res.status}` };
    const v = await res.json();
    return {
      ok: true, loggedIn: true,
      invite: { code: text(v.code), text: text(v.share_text), used: count(v.use_count), max: count(v.max_uses), left: count(v.uses_remaining) },
    };
  })()
    .catch((e) => ({ ok: false, error: String(e?.message ?? e) }))
    .then((r) => { st.result = { pending: false, ...r }; st.running = false; });
  return JSON.stringify({ ok: true, pending: true });
})()

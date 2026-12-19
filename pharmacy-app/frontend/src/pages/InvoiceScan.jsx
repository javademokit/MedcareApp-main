import { useEffect, useMemo, useRef, useState } from 'react';
import api, { errMsg } from '../api';
import { useAuth } from '../auth';

const HEADER_FIELDS = [
  ['Supplier', [['supplierName', 'Supplier name'], ['supplierGstin', 'Supplier GSTIN'], ['drugLicenceNo', 'Drug licence no.'], ['supplierPhone', 'Phone'], ['supplierAddress', 'Address', true]]],
  ['Invoice', [['invoiceNo', 'Invoice number'], ['invoiceDate', 'Invoice date'], ['totalItems', 'Number of items']]],
  ['Amounts', [['subtotal', 'Subtotal'], ['discountAmount', 'Discount'], ['taxableAmount', 'Taxable amount'], ['cgstAmount', 'CGST'], ['sgstAmount', 'SGST'], ['igstAmount', 'IGST'], ['roundOff', 'Round off'], ['grandTotal', 'Invoice total']]],
];

const ITEM_COLS = [
  ['itemName', 'Medicine', 'w-name'], ['manufacturer', 'Maker', ''], ['packing', 'Pack', 'w-s'], ['hsnCode', 'HSN', 'w-s'], ['batchNo', 'Batch', 'w-s'],
  ['expiry', 'Expiry', 'w-s'], ['qty', 'Qty', 'w-n'], ['freeQty', 'Free', 'w-n'], ['mrp', 'MRP', 'w-n'], ['rate', 'Rate', 'w-n'],
  ['discountPercent', 'Disc %', 'w-n'], ['gstPercent', 'GST %', 'w-n'], ['totalAmount', 'Amount', 'w-n'],
];

const HEAD_KEYS = HEADER_FIELDS.flatMap(([, f]) => f.map(([k]) => k));
const ITEM_KEYS = ITEM_COLS.map(([k]) => k);

const CHATGPT_PROMPT = `You are reading photos of an Indian pharmacy supplier tax invoice. The buyer is a pharmacy; extract what the SUPPLIER printed. Several photos are pages of one invoice; merge all item rows in printed order.
Copy values exactly as printed. Never calculate or guess. If a value is blank or unclear use null. qty is the billed quantity, not the free quantity. Use the current MRP if there is an old MRP. rate is the supplier rate per unit before GST. Keep expiry and invoiceDate exactly as printed. Numbers are plain digits with a dot, no symbols or commas.
Reply with ONLY this JSON and nothing else:
{"header":{${HEAD_KEYS.map((k) => `"${k}":null`).join(',')}},"items":[{${ITEM_KEYS.map((k) => `"${k}":null`).join(',')}}],"notes":null}
One object in "items" per medicine row. Use "notes" for anything a person should double-check.`;

function parsePasted(text) {
  const a = text.indexOf('{'); const b = text.lastIndexOf('}');
  if (a < 0 || b < a) throw new Error('No details found in the pasted text. Copy the whole reply from ChatGPT.');
  const j = JSON.parse(text.slice(a, b + 1));
  const header = Object.fromEntries(HEAD_KEYS.map((k) => [k, j.header?.[k] ?? null]));
  const items = (Array.isArray(j.items) ? j.items : []).map((it) => Object.fromEntries(ITEM_KEYS.map((k) => [k, it?.[k] ?? null])));
  return { header, items, notes: j.notes ?? null };
}

/** Shrinks a phone photo in the browser so several of them upload quickly. */
function shrink(file) {
  return new Promise((resolve) => {
    const img = new Image();
    const url = URL.createObjectURL(file);
    img.onload = () => {
      const max = 2200;
      const r = Math.min(1, max / Math.max(img.width, img.height));
      const c = document.createElement('canvas');
      c.width = Math.round(img.width * r); c.height = Math.round(img.height * r);
      c.getContext('2d').drawImage(img, 0, 0, c.width, c.height);
      c.toBlob((b) => { URL.revokeObjectURL(url); resolve(b ? new File([b], (file.name || 'invoice').replace(/\.\w+$/, '') + '.jpg', { type: 'image/jpeg' }) : file); }, 'image/jpeg', 0.88);
    };
    img.onerror = () => { URL.revokeObjectURL(url); resolve(file); };
    img.src = url;
  });
}

export default function InvoiceScan() {
  const { hasRole } = useAuth();
  const isAdmin = hasRole('ADMIN');
  const [files, setFiles] = useState([]);
  const [busy, setBusy] = useState(false);
  const [err, setErr] = useState('');
  const [note, setNote] = useState('');
  const [data, setData] = useState(null);
  const [aiReady, setAiReady] = useState(true);
  const [drag, setDrag] = useState(false);
  const input = useRef();
  const [mode, setMode] = useState('manual');
  const [pasted, setPasted] = useState('');

  useEffect(() => {
    if (isAdmin) api.get('/settings/ai').then(({ data: d }) => { setAiReady(d.keySet); if (d.keySet) setMode('auto'); }).catch(() => {});
  }, [isAdmin]);

  const previews = useMemo(() => files.map((f) => URL.createObjectURL(f)), [files]);
  useEffect(() => () => previews.forEach((u) => URL.revokeObjectURL(u)), [previews]);

  const addFiles = (list) => {
    const imgs = Array.from(list || []).filter((f) => f.type.startsWith('image/'));
    if (!imgs.length) { setErr('Choose photos of the invoice (JPG, PNG or WebP).'); return; }
    setErr('');
    setFiles((cur) => [...cur, ...imgs].slice(0, 5));
  };

  const read = async () => {
    setBusy(true); setErr(''); setNote('');
    try {
      const form = new FormData();
      for (const f of await Promise.all(files.map(shrink))) form.append('files', f);
      const { data: d } = await api.post('/ai/invoice-scan', form, { timeout: 200000 });
      setData(d);
    } catch (e) { setErr(errMsg(e)); } finally { setBusy(false); }
  };

  const setHead = (k, v) => setData((d) => ({ ...d, header: { ...d.header, [k]: v } }));
  const setItem = (i, k, v) => setData((d) => ({ ...d, items: d.items.map((it, n) => (n === i ? { ...it, [k]: v } : it)) }));
  const removeItem = (i) => setData((d) => ({ ...d, items: d.items.filter((_, n) => n !== i) }));
  const addItem = () => setData((d) => ({ ...d, items: [...d.items, Object.fromEntries(ITEM_COLS.map(([k]) => [k, null]))] }));
  const copyPrompt = async () => {
    try { await navigator.clipboard.writeText(CHATGPT_PROMPT); setNote('Instructions copied. Paste them into ChatGPT together with the photos.'); setErr(''); } catch { setErr('Could not copy. Allow clipboard access and try again.'); }
  };
  const fillFromPaste = () => {
    try { setData(parsePasted(pasted)); setErr(''); setNote(''); } catch (e) { setErr(e instanceof SyntaxError ? 'The pasted text is not complete. Copy the whole reply from ChatGPT and try again.' : e.message); }
  };
  const clear = () => {
    setPasted(''); setFiles([]); setData(null); setErr(''); setNote(''); };

  const copyJson = async () => {
    try { await navigator.clipboard.writeText(JSON.stringify(data, null, 2)); setNote('Details copied.'); } catch { setErr('Could not copy. Select the details by hand.'); }
  };

  const itemsTotal = data ? data.items.reduce((t, i) => t + (Number(i.totalAmount) || 0), 0) : 0;
  const printed = data ? Number(data.header.grandTotal) || 0 : 0;

  return (
    <>
      <div className="head">
        <div>
          <h1>Scan purchase bill</h1>
          <p className="import-help">Upload photos of a supplier invoice. ChatGPT reads it and puts each detail in its own box for you to check.</p>
        </div>
        {data && <button className="btn ghost" onClick={clear}>Scan another invoice</button>}
      </div>

      {!data && (
        <div className="set-tabs" role="tablist">
          <button className={mode === 'manual' ? 'on' : ''} onClick={() => setMode('manual')}>Use ChatGPT website (no key)</button>
          <button className={mode === 'auto' ? 'on' : ''} onClick={() => setMode('auto')}>Automatic (needs OpenAI key)</button>
        </div>
      )}
      {mode === 'auto' && !aiReady && !data && (
        <div className="alert warn">The OpenAI key is not set yet. An admin can add it in Settings, under the AI tab, or use the ChatGPT website tab instead.</div>
      )}
      {err && <div className="alert err" role="alert">{err}</div>}
      {note && <div className="alert ok" role="status">{note}</div>}

      {!data && mode === 'manual' && (
        <section className="scan-card">
          <h2>Use your own ChatGPT login</h2>
          <ol className="scan-steps">
            <li>Copy the instructions. <button type="button" className="btn sm" onClick={copyPrompt}>Copy instructions</button></li>
            <li>Open <a href="https://chatgpt.com" target="_blank" rel="noreferrer">chatgpt.com</a>, sign in with your email, attach the invoice photos and paste the instructions.</li>
            <li>Copy ChatGPT's whole reply and paste it here.</li>
          </ol>
          <textarea className="scan-paste" rows={8} placeholder="Paste ChatGPT's reply here" value={pasted} onChange={(e) => setPasted(e.target.value)} />
          <div className="scan-actions">
            <button className="btn" disabled={!pasted.trim()} onClick={fillFromPaste}>Fill the boxes</button>
            <small className="checkout-help">This uses your ChatGPT account, so no API key is needed. The photos go to OpenAI through your own ChatGPT page.</small>
          </div>
        </section>
      )}

      {!data && mode === 'auto' && (
        <section className="scan-card">
          <div className={'scan-drop' + (drag ? ' on' : '')}
            onDragOver={(e) => { e.preventDefault(); setDrag(true); }} onDragLeave={() => setDrag(false)}
            onDrop={(e) => { e.preventDefault(); setDrag(false); addFiles(e.dataTransfer.files); }}>
            <b>Drop invoice photos here</b>
            <span>or</span>
            <button type="button" className="btn" onClick={() => input.current.click()}>Choose photos</button>
            <small>Up to 5 photos of one invoice, in page order. A straight, well-lit photo reads best.</small>
            <input ref={input} type="file" accept="image/*" multiple hidden onChange={(e) => { addFiles(e.target.files); e.target.value = ''; }} />
          </div>
          {files.length > 0 && (
            <>
              <div className="scan-thumbs">
                {previews.map((u, i) => (
                  <figure key={u}>
                    <img src={u} alt={`Invoice page ${i + 1}`} />
                    <figcaption>Page {i + 1}</figcaption>
                    <button type="button" className="link" onClick={() => setFiles((cur) => cur.filter((_, n) => n !== i))}>Remove</button>
                  </figure>
                ))}
              </div>
              <div className="scan-actions">
                <button className="btn" disabled={busy} onClick={read}>{busy ? 'Reading the invoice…' : 'Read invoice'}</button>
                <small className="checkout-help">The photos are sent to OpenAI (ChatGPT) to be read. Nothing is saved to your stock.</small>
              </div>
            </>
          )}
        </section>
      )}

      {data && (
        <>
          {data.notes && <div className="alert warn"><b>Please check:</b> {data.notes}</div>}
          {printed > 0 && Math.abs(itemsTotal - printed) > 1 && (
            <div className="alert warn">The item amounts add up to ₹{itemsTotal.toFixed(2)} but the invoice total is ₹{printed.toFixed(2)}. Some rows may be missing or misread (tax and discount can also explain a gap).</div>
          )}
          {HEADER_FIELDS.map(([title, fields]) => (
            <section key={title} className="scan-card">
              <h2>{title}</h2>
              <div className="scan-grid">
                {fields.map(([k, label, wide]) => (
                  <label key={k} className={'f' + (wide ? ' wide' : '')}>{label}
                    <input value={data.header[k] ?? ''} placeholder="Not found" onChange={(e) => setHead(k, e.target.value === '' ? null : e.target.value)} />
                  </label>
                ))}
              </div>
            </section>
          ))}
          <section className="scan-card">
            <div className="scan-row-head">
              <h2>Medicines ({data.items.length})</h2>
              <button className="btn ghost sm" onClick={addItem}>Add a row</button>
            </div>
            <div className="scan-table-wrap">
              <table className="scan-table">
                <thead><tr><th>#</th>{ITEM_COLS.map(([k, l]) => <th key={k}>{l}</th>)}<th /></tr></thead>
                <tbody>
                  {data.items.map((it, i) => (
                    <tr key={i}>
                      <td>{i + 1}</td>
                      {ITEM_COLS.map(([k, , cls]) => (
                        <td key={k}><input className={cls} value={it[k] ?? ''} placeholder="-" onChange={(e) => setItem(i, k, e.target.value === '' ? null : e.target.value)} /></td>
                      ))}
                      <td><button className="link" onClick={() => removeItem(i)}>Remove</button></td>
                    </tr>
                  ))}
                  {!data.items.length && <tr><td colSpan={ITEM_COLS.length + 2} className="empty">No medicine rows were found. Try a clearer photo.</td></tr>}
                </tbody>
              </table>
            </div>
          </section>
          <div className="scan-actions">
            <button className="btn" onClick={copyJson}>Copy details</button>
            <button className="btn ghost" onClick={clear}>Scan another invoice</button>
          </div>
        </>
      )}
    </>
  );
}

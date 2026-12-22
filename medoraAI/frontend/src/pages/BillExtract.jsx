import { useEffect, useMemo, useRef, useState } from 'react';
import { extractBill } from '../services/api';
import './BillExtract.css';

const ACCEPT = '.pdf,.png,.jpg,.jpeg,.webp,.bmp,.tif,.tiff,.gif';
const MAX_MB = 25;

// Standard columns for every bill, whatever its layout. [key, heading, numeric, money]
const ITEM_COLS = [
  ['qty', 'Qty', true, false],
  ['freeQty', 'Free Qty', true, false],
  ['itemName', 'Item name / description', false, false],
  ['batchNo', 'Batch no.', false, false],
  ['expiryDate', 'Expiry date', false, false],
  ['hsn', 'HSN no.', false, false],
  ['mrp', 'MRP', true, true],
  ['sellRate', 'S.Rate', true, true],
];

const isEmpty = (v) => v === null || v === undefined || (typeof v === 'string' && !v.trim());
const fmt = (v, money) => {
  if (isEmpty(v)) return '—';
  if (money) {
    const n = Number(String(v).replace(/[^0-9.-]/g, ''));
    if (!Number.isNaN(n) && String(v).trim() !== '') return n.toLocaleString('en-IN', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
  }
  return typeof v === 'object' ? JSON.stringify(v) : String(v);
};
const csvCell = (v) => `"${(isEmpty(v) ? '' : String(v)).replace(/"/g, '""')}"`;

function BillExtract() {
  const [file, setFile] = useState(null);
  const [preview, setPreview] = useState('');
  const [drag, setDrag] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [result, setResult] = useState(null);
  const [showText, setShowText] = useState(false);
  const inputRef = useRef(null);

  useEffect(() => () => { if (preview) URL.revokeObjectURL(preview); }, [preview]);

  const pick = (f) => {
    setError('');
    setResult(null);
    if (!f) return;
    if (f.size > MAX_MB * 1024 * 1024) { setError(`File is larger than ${MAX_MB} MB.`); return; }
    const ext = f.name.split('.').pop().toLowerCase();
    if (!ACCEPT.split(',').includes(`.${ext}`)) { setError('Upload a PDF or an image (JPG, PNG, WEBP).'); return; }
    setFile(f);
    setPreview(f.type.startsWith('image/') ? URL.createObjectURL(f) : '');
  };

  const run = async () => {
    if (!file) return;
    setBusy(true);
    setError('');
    setResult(null);
    try {
      setResult(await extractBill(file));
    } catch (e) {
      setError(e.message || 'Could not read this bill.');
    } finally {
      setBusy(false);
    }
  };

  const bill = useMemo(() => result?.bill || {}, [result]);
  const items = Array.isArray(bill.items) ? bill.items : [];

  const downloadCsv = () => {
    const rows = [];
    rows.push(['#', ...ITEM_COLS.map(([, l]) => l)]);
    items.forEach((it, i) => rows.push([i + 1, ...ITEM_COLS.map(([k]) => it?.[k])]));
    rows.push([]);
    rows.push(['', 'Total Amount', bill.invoiceTotal]);
    const csv = rows.map((r) => r.map(csvCell).join(',')).join('\n');
    const url = URL.createObjectURL(new Blob([`\uFEFF${csv}`], { type: 'text/csv;charset=utf-8' }));
    const a = document.createElement('a');
    a.href = url;
    a.download = `${(file?.name || 'bill').replace(/\.[^.]+$/, '')}-extracted.csv`;
    a.click();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
  };

  return (
    <div className="bill-page">
      <div className="bill-head">
        <h2>🧾 Bill Extract</h2>
        <p>Upload a bill as a PDF or a photo. Medora AI reads it and lays out every detail in tables.</p>
      </div>

      <div
        className={`bill-drop${drag ? ' drag' : ''}${file ? ' has-file' : ''}`}
        onDragOver={(e) => { e.preventDefault(); setDrag(true); }}
        onDragLeave={() => setDrag(false)}
        onDrop={(e) => { e.preventDefault(); setDrag(false); pick(e.dataTransfer.files?.[0]); }}
        onClick={() => inputRef.current?.click()}
        role="button" tabIndex={0}
        onKeyDown={(e) => { if (e.key === 'Enter' || e.key === ' ') inputRef.current?.click(); }}
      >
        <input ref={inputRef} type="file" accept={ACCEPT} hidden onChange={(e) => { pick(e.target.files?.[0]); e.target.value = ''; }} />
        {file ? (
          <div className="bill-file">
            {preview ? <img src={preview} alt="Bill preview" /> : <span className="bill-file-icon">PDF</span>}
            <div>
              <strong>{file.name}</strong>
              <small>{(file.size / 1024).toFixed(0)} KB · click to choose another file</small>
            </div>
          </div>
        ) : (
          <>
            <span className="bill-drop-icon">⬆</span>
            <strong>Drop a bill here, or click to upload</strong>
            <small>PDF, JPG, PNG or WEBP · up to {MAX_MB} MB</small>
          </>
        )}
      </div>

      <div className="bill-actions">
        <button className="bill-btn" disabled={!file || busy} onClick={run}>
          {busy ? 'Reading bill…' : 'Extract details'}
        </button>
        {result && <button className="bill-btn ghost" onClick={downloadCsv}>Download CSV</button>}
        {busy && <span className="bill-wait">This can take up to a minute on the local AI model.</span>}
      </div>

      {error && <div className="bill-alert err">{error}</div>}

      {result && (
        <div className="bill-result">
          <div className="bill-meta">
            <span>Read using <b>{result.method}</b></span>
            {result.pages > 1 && <span>{result.pages} pages</span>}
            <span>{result.seconds}s</span>
          </div>
          {result.warnings?.length > 0 && (
            <div className="bill-alert warn">
              {result.warnings.map((w) => <div key={w}>⚠ {w}</div>)}
            </div>
          )}

          <section className="bill-card">
            <h3>Items <span className="bill-count">{items.length}</span></h3>
            <div className="bill-scroll">
              <table className="bill-table">
                <thead>
                  <tr><th>#</th>{ITEM_COLS.map(([k, l, n]) => <th key={k} className={n ? 'num' : ''}>{l}</th>)}</tr>
                </thead>
                <tbody>
                  {items.map((it, i) => (
                    <tr key={i}>
                      <td>{i + 1}</td>
                      {ITEM_COLS.map(([k, , n, money]) => (
                        <td key={k} className={`${n ? 'num' : ''}${k === 'itemName' ? ' bill-name' : ''}`}>{fmt(it?.[k], money)}</td>
                      ))}
                    </tr>
                  ))}
                  {!items.length && <tr><td colSpan={ITEM_COLS.length + 1} className="bill-muted">No item lines were found.</td></tr>}
                </tbody>
              </table>
            </div>
            <div className="bill-grand">
              <span>Total Amount</span>
              <strong>{isEmpty(bill.invoiceTotal) ? '—' : `₹ ${fmt(bill.invoiceTotal, true)}`}</strong>
            </div>
          </section>

          <button className="bill-link" onClick={() => setShowText((s) => !s)}>
            {showText ? 'Hide' : 'Show'} the text read from the bill
          </button>
          {showText && <pre className="bill-raw">{result.rawText}</pre>}
        </div>
      )}
    </div>
  );
}

export default BillExtract;

import { useEffect, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import api, { errMsg } from '../api';
import BillGrid, { BillTabs } from '../components/BillGrid';

let rowKey = 0;
const today = () => new Date().toLocaleDateString('en-CA');
const withKeys = (tables) => tables.map((t) => ({ ...t, rows: t.rows.map((r) => ({ ...r, key: ++rowKey })) }));

/** Upload a supplier bill, check its table and save it in the database. The pharmacy computer reads it: no AI, no internet. */
export default function BillTable() {
  const [file, setFile] = useState(null);
  const [view, setView] = useState('');
  const [bill, setBill] = useState(null);
  const [tables, setTables] = useState([]);
  const [details, setDetails] = useState({ supplierId: '', invoiceNo: '', invoiceDate: '', billTotal: '' });
  const [busy, setBusy] = useState('');
  const [saved, setSaved] = useState(null);
  const [err, setErr] = useState('');
  const [suppliers, setSuppliers] = useState(null);
  const [drag, setDrag] = useState(false);
  const input = useRef();

  useEffect(() => () => { if (view) URL.revokeObjectURL(view); }, [view]);

  // Also after coming back from Supplier Registration in the other browser tab.
  useEffect(() => {
    const load = () => api.get('/suppliers', { params: { active: true } })
      .then(({ data }) => setSuppliers([...data].sort((a, b) => a.name.localeCompare(b.name))))
      .catch((e) => setErr(`Suppliers could not be loaded. ${errMsg(e)}`));
    load();
    window.addEventListener('focus', load);
    return () => window.removeEventListener('focus', load);
  }, []);

  const reset = () => {
    setFile(null); setView(''); setBill(null); setTables([]); setSaved(null); setErr('');
    setDetails({ supplierId: '', invoiceNo: '', invoiceDate: '', billTotal: '' });
  };

  const read = async (picked) => {
    if (!picked || busy || saved) return;
    if (!details.supplierId) { setErr('Select the supplier first.'); return; }
    if (!/\.(pdf|jpe?g|png)$/i.test(picked.name)) { setErr('Choose a PDF, JPG or PNG file.'); return; }
    if (bill && !saved && !window.confirm('This bill is not saved. Open another one without saving it?')) return;
    setFile(picked); setView(URL.createObjectURL(picked)); setBill(null); setTables([]); setSaved(null); setErr(''); setBusy('read');
    try {
      const form = new FormData();
      form.append('file', picked);
      const { data } = await api.post('/bill-text/table', form, { timeout: 300000 });
      setBill(data);
      setTables(withKeys(data.tables));
      setDetails((d) => ({ ...d, invoiceNo: data.details.invoiceNo || '', invoiceDate: data.details.invoiceDate || '', billTotal: data.details.billTotal || '' }));
    } catch (e) {
      setErr(errMsg(e));
    } finally {
      setBusy('');
    }
  };

  const change = (n, rows) => { setTables((all) => all.map((t, i) => (i === n ? { ...t, rows: rows(t) } : t))); };
  const edit = (n) => (i, k, text) => change(n, (t) => t.rows.map((r, x) => (x === i
    ? { ...r, edited: true, cells: r.cells.map((c, y) => (y === k ? { text, doubtful: false } : c)) } : r)));
  const remove = (n) => (i) => change(n, (t) => t.rows.filter((_, x) => x !== i));
  const add = (n) => change(n, (t) => [...t.rows, { key: ++rowKey, edited: true, check: 'NONE', cells: t.headings.map(() => ({ text: '', doubtful: false })) }]);

  const save = async (e) => {
    e.preventDefault();
    if (busy) return;
    setErr(''); setBusy('save');
    try {
      const body = { ...details, invoiceDate: details.invoiceDate || null, text: bill.text,
        tables: tables.map(({ headings, kinds, figures, rows }) => ({ headings, kinds, figures, rows: rows.map(({ cells, check }) => ({ cells, check })) })) };
      const form = new FormData();
      form.append('file', file);
      form.append('bill', new Blob([JSON.stringify(body)], { type: 'application/json' }));
      const { data } = await api.post('/bill-text/bills', form, { timeout: 120000 });
      setTables(withKeys(data.tables));
      setSaved(data);
    } catch (e2) {
      setErr(errMsg(e2));
    } finally {
      setBusy('');
    }
  };

  const download = () => {
    const url = URL.createObjectURL(new Blob([bill.text], { type: 'text/plain;charset=utf-8' }));
    const a = document.createElement('a');
    a.href = url; a.download = bill.fileName; a.click();
    URL.revokeObjectURL(url);
  };

  const rows = tables.flatMap((t) => t.rows);
  const wrong = rows.filter((r) => r.check === 'WRONG' && !r.edited).length;
  const unclear = rows.reduce((n, r) => n + r.cells.filter((c) => c.doubtful).length, 0);
  const field = (name) => ({ value: details[name], onChange: (e) => setDetails({ ...details, [name]: e.target.value }), disabled: !!saved || busy === 'save' });

  const supplier = suppliers?.find((s) => s.id === details.supplierId);
  const onBill = bill && !saved && suppliers?.find((s) => s.id === bill.details.supplierId && s.id !== details.supplierId);

  return (
    <>
      <div className="head">
        <div>
          <h1>Import Supplier Invoices AI</h1>
          <p className="import-help">Select the supplier, upload the bill, check it and save it. No AI is used. Stock changes only when you add the saved bill to billing stock.</p>
        </div>
      </div>
      <BillTabs />

      <section className="scan-card">
        <div className="bill-supplier">
          <label className="f"><span>Supplier <i className="must">*</i></span>
            <select required value={details.supplierId} disabled={!suppliers || !!saved || !!busy} onChange={(e) => { setDetails({ ...details, supplierId: e.target.value }); setErr(''); }}>
              <option value="">{suppliers ? 'Select supplier' : 'Loading suppliers…'}</option>
              {suppliers?.map((s) => <option key={s.id} value={s.id}>{s.name}{s.gstin ? ` · ${s.gstin}` : ''}</option>)}
            </select>
          </label>
          {!saved && <small>Not in the list? <a href="/suppliers" target="_blank" rel="noreferrer">Register the supplier</a>, then come back here.</small>}
        </div>
        <div className={'scan-drop bill-drop' + (drag ? ' on' : '')}
          onDragOver={(e) => { e.preventDefault(); setDrag(true); }} onDragLeave={() => setDrag(false)}
          onDrop={(e) => { e.preventDefault(); setDrag(false); read(e.dataTransfer.files[0]); }}>
          <b>{file ? file.name : supplier ? `Drop the bill of ${supplier.name} here, or choose it` : 'Select the supplier first, then upload the bill'}</b>
          {saved
            ? <button type="button" className="btn" onClick={reset}>Upload another bill</button>
            : <button type="button" className={'btn' + (bill ? ' ghost' : '')} disabled={!!busy || !details.supplierId} onClick={() => input.current.click()}>{file ? 'Choose another bill' : 'Choose PDF or photo'}</button>}
          <small>PDF, JPG or PNG. A flat, sharp, well-lit photo reads best.</small>
          <input ref={input} type="file" accept=".pdf,.jpg,.jpeg,.png" hidden onChange={(e) => { read(e.target.files[0]); e.target.value = ''; }} />
        </div>
      </section>

      {busy === 'read' && <div className="alert ok" role="status">Reading the bill. This can take up to 30 seconds.</div>}
      {err && !bill && <div className="alert err" role="alert">{err}</div>}

      {bill && (
        <form className="scan-card" onSubmit={save}>
          <div className="scan-row-head">
            <h2>Medicines ({rows.length})</h2>
            <button type="button" className="btn ghost sm" onClick={download}>Download text file</button>
          </div>
          {tables.length === 0 && <div className="alert warn">No medicine table was found on this bill. Try a straighter, sharper photo. You can still save the bill with its text.</div>}
          {rows.length > 0 && !bill.exact && !saved && (
            <p className="bill-note">
              Letters and numbers can be misread. Compare with the bill; click a value to correct it.
              {unclear > 0 && <> <mark>Yellow</mark> = not read clearly.</>}
              {wrong > 0 && <> <span className="bill-check wrong">Check</span> = quantity × rate does not match the printed amount ({wrong} {wrong === 1 ? 'row' : 'rows'}).</>}
            </p>
          )}
          {tables.map((t, n) => (
            <div key={n}>
              <BillGrid table={t} onEdit={saved || busy ? undefined : edit(n)} onRemove={saved || busy ? undefined : remove(n)} />
              {!saved && <button type="button" className="btn ghost sm bill-add" disabled={!!busy} onClick={() => add(n)}>Add a row</button>}
            </div>
          ))}

          {onBill && (
            <div className="alert warn">The GST number on this bill is of <b>{onBill.name}</b>, but you selected <b>{supplier?.name || 'no supplier'}</b>.{' '}
              <button type="button" className="btn ghost sm" disabled={!!busy} onClick={() => setDetails({ ...details, supplierId: onBill.id })}>Use {onBill.name}</button>
            </div>
          )}
          {!saved && <p className="bill-note"><b>Check these with the bill.</b> <i className="must">*</i> = must be filled.</p>}
          <div className="scan-grid bill-details">
            <label className="f"><span>Invoice number <i className="must">*</i></span><input type="text" required maxLength={60} {...field('invoiceNo')} /></label>
            <label className="f"><span>Invoice date <i className="must">*</i></span><input type="date" required max={today()} {...field('invoiceDate')} /></label>
            <label className="f">Uploaded date (automatic)<input type="date" value={today()} readOnly tabIndex={-1} /></label>
            <label className="f">Bill total (₹)<input type="text" inputMode="decimal" maxLength={20} {...field('billTotal')} /></label>
          </div>
          {err && <div className="alert err" role="alert">{err}</div>}
          {saved
            ? <div className="alert ok" role="status">Invoice {saved.invoiceNo} of {saved.supplierName} is saved with {saved.medicines} medicines. <Link to={`/saved-bills?id=${saved.id}`}>Open it in Saved invoices</Link>
                {!saved.inStock && <p className="bill-next"><Link className="btn" to={`/saved-bills?id=${saved.id}&stock=1`}>Add its medicines to billing stock</Link> Until then they do not show in Generate Medical Bills.</p>}</div>
            : <button type="submit" className="btn" disabled={!!busy || !details.supplierId}>{busy === 'save' ? 'Saving…' : 'Save in database'}</button>}
        </form>
      )}

      {file && view && (
        <section className="scan-card">
          <h2>Your bill</h2>
          {/\.pdf$/i.test(file.name) ? <iframe className="bill-view" src={view} title="Uploaded bill" /> : <img className="bill-photo" src={view} alt="Uploaded bill" />}
        </section>
      )}

      {bill && (
        <details className="scan-card">
          <summary>All text read from the bill</summary>
          <pre className="bill-text">{bill.text}</pre>
        </details>
      )}
    </>
  );
}

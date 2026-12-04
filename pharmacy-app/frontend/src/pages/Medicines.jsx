import { useEffect, useRef, useState } from 'react';
import api, { errMsg } from '../api';
import { useAuth } from '../auth';
import { Empty, Field, Modal, ScheduleBadge } from '../components/ui';

const blank = { brandName: '', genericName: '', manufacturer: '', dosageForm: 'Tablet', unitsPerPack: 10, hsnCode: '', gstPercent: 12, schedule: 'OTC', storage: 'ROOM', reorderLevel: 0, barcode: '' };

export default function Medicines() {
  const { hasRole } = useAuth();
  const canEdit = hasRole('ADMIN', 'MANAGER', 'PHARMACIST');
  const [rows, setRows] = useState([]);
  const [q, setQ] = useState('');
  const [form, setForm] = useState(null);
  const [err, setErr] = useState('');
  const [importing, setImporting] = useState(false);
  const [importResult, setImportResult] = useState(null);
  const importInput = useRef(null);
  const isAdmin = hasRole('ADMIN');

  const load = () => api.get('/medicines', { params: { q } }).then((r) => setRows(r.data));
  useEffect(() => { const t = setTimeout(load, 250); return () => clearTimeout(t); }, [q]);

  const save = async (e) => {
    e.preventDefault(); setErr('');
    const body = { ...form, unitsPerPack: +form.unitsPerPack, gstPercent: +form.gstPercent, reorderLevel: +form.reorderLevel };
    try {
      form.id ? await api.put(`/medicines/${form.id}`, body) : await api.post('/medicines', body);
      setForm(null); load();
    } catch (x) { setErr(errMsg(x)); }
  };
  const set = (k) => (e) => setForm({ ...form, [k]: e.target.value });

  const downloadTemplate = async () => {
    setErr('');
    try {
      const { data } = await api.get('/medicines/import-template', { responseType: 'blob' });
      const url = URL.createObjectURL(data);
      const link = document.createElement('a');
      link.href = url;
      link.download = 'medicine-import-template.xlsx';
      document.body.appendChild(link);
      link.click();
      link.remove();
      window.setTimeout(() => URL.revokeObjectURL(url), 1000);
    } catch (e) {
      setErr(errMsg(e));
    }
  };

  const importExcel = async (e) => {
    const file = e.target.files?.[0];
    e.target.value = '';
    if (!file) return;
    setErr('');
    setImportResult(null);
    setImporting(true);
    const data = new FormData();
    data.append('file', file);
    try {
      const { data: result } = await api.post('/medicines/import', data);
      setImportResult(result);
      load().catch((x) => setErr(`Import finished, but the medicine list could not refresh: ${errMsg(x)}`));
    } catch (x) {
      setErr(errMsg(x));
    } finally {
      setImporting(false);
    }
  };

  return (
    <>
      <div className="head">
        <h1>Medicines</h1>
        <div className="row">
          <input style={{ width: 260 }} placeholder="Search brand, salt or barcode" value={q} onChange={(e) => setQ(e.target.value)} />
          {isAdmin && (
            <>
              <button className="btn ghost" onClick={downloadTemplate} disabled={importing}>Download Excel template</button>
              <button className="btn" onClick={() => importInput.current?.click()} disabled={importing}>
                {importing ? 'Importing...' : 'Import Excel'}
              </button>
              <input ref={importInput} type="file" accept=".xlsx,.xls" hidden onChange={importExcel} />
            </>
          )}
          {canEdit && <button className="btn" onClick={() => { setErr(''); setForm(blank); }}>Add medicine</button>}
        </div>
      </div>
      {err && !form && <div className="alert err">{err}</div>}
      {isAdmin && <div className="import-help">Download the template and fill one medicine per row (up to 500). Brand name, units per pack, GST, and schedule are required. Use Purchases for supplier, batch, expiry, MRP, and stock.</div>}
      {importResult && (
        <div className={`alert ${importResult.rejected ? 'warn' : 'ok'}`}>
          <b>Imported {importResult.imported}; rejected {importResult.rejected}.</b>
          {!!importResult.errors?.length && (
            <ul className="import-errors">{importResult.errors.map((message, index) => <li key={index}>{message}</li>)}</ul>
          )}
        </div>
      )}
      <div className="scroll">
        <table className="tbl">
          <thead><tr><th>Brand</th><th>Salt / generic</th><th>Schedule</th><th className="num">Units/pack</th><th className="num">GST %</th><th>HSN</th><th className="num">Reorder at</th><th /></tr></thead>
          <tbody>
            {rows.map((m) => (
              <tr key={m.id}>
                <td><b>{m.brandName}</b><br /><small style={{ color: 'var(--muted)' }}>{m.manufacturer}</small></td>
                <td>{m.genericName}</td><td><ScheduleBadge value={m.schedule} /></td>
                <td className="num">{m.unitsPerPack}</td><td className="num">{Number(m.gstPercent)}</td><td>{m.hsnCode}</td><td className="num">{m.reorderLevel}</td>
                <td>{canEdit && <button className="link" onClick={() => { setErr(''); setForm({ ...m }); }}>Edit</button>}</td>
              </tr>
            ))}
          </tbody>
        </table>
        {!rows.length && <Empty>No medicines match. Add one to start tracking stock.</Empty>}
      </div>

      {form && (
        <Modal title={form.id ? 'Edit medicine' : 'Add medicine'} onClose={() => setForm(null)}>
          {err && <div className="alert err">{err}</div>}
          <form className="form" onSubmit={save}>
            <Field label="Brand name"><input required value={form.brandName} onChange={set('brandName')} /></Field>
            <Field label="Salt / generic name"><input value={form.genericName || ''} onChange={set('genericName')} /></Field>
            <Field label="Manufacturer"><input value={form.manufacturer || ''} onChange={set('manufacturer')} /></Field>
            <Field label="Dosage form"><input value={form.dosageForm || ''} onChange={set('dosageForm')} /></Field>
            <Field label="Units per pack"><input type="number" min="1" required value={form.unitsPerPack} onChange={set('unitsPerPack')} /></Field>
            <Field label="HSN code"><input value={form.hsnCode || ''} onChange={set('hsnCode')} /></Field>
            <Field label="GST %"><select value={Number(form.gstPercent)} onChange={set('gstPercent')}>{[0, 5, 12, 18, 28].map((g) => <option key={g} value={g}>{g}</option>)}</select></Field>
            <Field label="Schedule">
              <select value={form.schedule} onChange={set('schedule')}>{['OTC', 'G', 'H', 'H1', 'X', 'NDPS'].map((s) => <option key={s}>{s}</option>)}</select>
            </Field>
            <Field label="Storage">
              <select value={form.storage || 'ROOM'} onChange={set('storage')}><option value="ROOM">Room temperature</option><option value="COLD">Cold chain (2 to 8 C)</option><option value="PROTECT_LIGHT">Protect from light</option></select>
            </Field>
            <Field label="Reorder level (units)"><input type="number" min="0" value={form.reorderLevel} onChange={set('reorderLevel')} /></Field>
            <Field label="Barcode" full><input value={form.barcode || ''} onChange={set('barcode')} /></Field>
            <div className="full row"><button className="btn">Save medicine</button></div>
          </form>
        </Modal>
      )}
    </>
  );
}

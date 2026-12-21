import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import api, { errMsg } from '../api';
import { useAuth } from '../auth';
import { date, dateTime, money } from '../fmt';
import { Empty, Field } from '../components/ui';
import PoweredBy from '../components/PoweredBy';

const iso = (d) => {
  const x = new Date(d);
  return `${x.getFullYear()}-${String(x.getMonth() + 1).padStart(2, '0')}-${String(x.getDate()).padStart(2, '0')}`;
};
const daysAgo = (n) => { const d = new Date(); d.setDate(d.getDate() - n); return iso(d); };
const PRESETS = [
  ['Today', () => [iso(new Date()), iso(new Date())]],
  ['Yesterday', () => [daysAgo(1), daysAgo(1)]],
  ['Last 7 days', () => [daysAgo(6), iso(new Date())]],
  ['Last 30 days', () => [daysAgo(29), iso(new Date())]],
];
const NO_SUPPLIER = 'NONE';

/** Same format as the Customer Invoices page. */
const discountLabel = (line) => {
  const amt = Number(line.discountAmount ?? 0);
  return amt > 0 ? `${money(amt)} (${(Number(line.discountPercent) || 0).toFixed(2)}%)` : '—';
};

export default function SupplierCatalog() {
  const { hasRole } = useAuth();
  const canView = hasRole('ADMIN', 'MANAGER', 'STOREKEEPER', 'AUDITOR');
  const [suppliers, setSuppliers] = useState([]);
  const [selected, setSelected] = useState([]); // empty = all suppliers
  const [preset, setPreset] = useState(0);
  const [[from, to], setRange] = useState(PRESETS[0][1]());
  const [data, setData] = useState(null);
  const [loading, setLoading] = useState(false);
  const [q, setQ] = useState('');
  const [msg, setMsg] = useState(null);
  const [exporting, setExporting] = useState('');

  useEffect(() => {
    if (!canView) return;
    api.get('/suppliers')
      .then(({ data: list }) => setSuppliers([...list].sort((a, b) => (a.name || '').localeCompare(b.name || ''))))
      .catch((e) => setMsg(errMsg(e)));
  }, [canView]);

  // loads on open (today, all suppliers) and whenever the filters change
  const load = useCallback(async () => {
    setLoading(true);
    setMsg(null);
    try {
      const params = new URLSearchParams();
      params.set('from', from);
      params.set('to', to);
      selected.forEach((id) => params.append('supplierIds', id));
      const { data: res } = await api.get(`/supplier-catalog/sales?${params.toString()}`);
      setData(res);
    } catch (e) {
      setMsg(errMsg(e));
    } finally {
      setLoading(false);
    }
  }, [from, to, selected]);

  useEffect(() => { if (canView) load(); }, [canView, load]);

  const rows = useMemo(() => {
    const term = q.trim().toLowerCase();
    return (data?.lines || []).filter((r) => !term
      || `${r.medicineName || ''} ${r.batchNo || ''} ${r.invoiceNo || ''} ${r.supplierName || ''}`.toLowerCase().includes(term));
  }, [data, q]);

  const totals = useMemo(() => ({
    medicines: new Set(rows.map((l) => l.medicineId)).size,
    bills: new Set(rows.map((l) => l.saleId)).size,
    units: rows.reduce((t, l) => t + Number(l.qty || 0), 0),
    amount: rows.reduce((t, l) => t + Number(l.amount || 0), 0),
  }), [rows]);

  const exportFile = async (kind) => {
    setExporting(kind);
    setMsg(null);
    try {
      const params = new URLSearchParams();
      params.set('from', from);
      params.set('to', to);
      selected.forEach((id) => params.append('supplierIds', id));
      if (q.trim()) params.set('q', q.trim());
      const { data: blob } = await api.get(`/supplier-catalog/sales.${kind}?${params.toString()}`, { responseType: 'blob' });
      const url = URL.createObjectURL(blob);
      const a = document.createElement('a');
      a.href = url;
      a.download = `historical-medical-bills-${from}${from === to ? '' : `-to-${to}`}.${kind}`;
      document.body.appendChild(a);
      a.click();
      a.remove();
      setTimeout(() => URL.revokeObjectURL(url), 1000);
    } catch (e) {
      let text = errMsg(e);
      const body = e?.response?.data;
      if (body instanceof Blob) { try { text = JSON.parse(await body.text()).error || text; } catch { /* keep text */ } }
      setMsg(text);
    } finally {
      setExporting('');
    }
  };

  if (!canView) return null;

  return (
    <>
      <div className="head">
        <h1>Historical Medical Bills</h1>
      </div>
      <p className="sub" style={{ marginTop: -8 }}>
        Every medicine sold on customer invoices, with the supplier you bought it from. Latest invoice first.
      </p>
      {msg && <div className="alert err" role="alert">{msg}</div>}

      <section className="panel" style={{ marginBottom: 12 }}>
        <div className="row" style={{ flexWrap: 'wrap', gap: 12, alignItems: 'flex-end' }}>
          <Field label="Suppliers">
            <SupplierPicker suppliers={suppliers} selected={selected} onChange={setSelected} />
          </Field>
          <div className="row" style={{ gap: 6, flexWrap: 'wrap' }}>
            {PRESETS.map(([label, fn], i) => (
              <button key={label} type="button" className={`btn sm ${preset === i ? '' : 'ghost'}`}
                onClick={() => { setPreset(i); setRange(fn()); }}>{label}</button>
            ))}
          </div>
          <Field label="From"><input type="date" value={from} max={to} onChange={(e) => { setPreset(-1); setRange([e.target.value, to]); }} /></Field>
          <Field label="To"><input type="date" value={to} min={from} max={iso(new Date())} onChange={(e) => { setPreset(-1); setRange([from, e.target.value]); }} /></Field>
        </div>
        <div className="row" style={{ gap: 18, marginTop: 10, flexWrap: 'wrap', color: 'var(--muted)' }}>
          <span><b style={{ color: 'var(--text, inherit)' }}>{totals.medicines}</b> medicines</span>
          <span><b style={{ color: 'var(--text, inherit)' }}>{totals.bills}</b> invoices</span>
          <span><b style={{ color: 'var(--text, inherit)' }}>{totals.units}</b> qty</span>
          <span><b style={{ color: 'var(--text, inherit)' }}>{money(totals.amount)}</b> amount</span>
        </div>
      </section>

      <div className="row" style={{ gap: 12, marginBottom: 8, flexWrap: 'wrap' }}>
        <input placeholder="Search medicine, batch, invoice no or supplier" value={q} onChange={(e) => setQ(e.target.value)} style={{ maxWidth: 340 }} />
        <div className="row" style={{ gap: 8, marginLeft: 'auto' }}>
          <button type="button" className="btn ghost sm" disabled={!!exporting || loading} onClick={() => exportFile('pdf')}>
            {exporting === 'pdf' ? 'Preparing PDF…' : 'Export PDF'}
          </button>
          <button type="button" className="btn ghost sm" disabled={!!exporting || loading} onClick={() => exportFile('xlsx')}>
            {exporting === 'xlsx' ? 'Preparing Excel…' : 'Export Excel'}
          </button>
        </div>
      </div>

      <div className="scroll" style={{ opacity: loading ? 0.55 : 1 }}>
        <table className="tbl">
          <thead>
            <tr>
              <th>Invoice date</th>
              <th>Supplier</th>
              <th>Medicine</th>
              <th>Batch</th>
              <th>Expiry</th>
              <th>HSN</th>
              <th className="num">Qty</th>
              <th className="num">MRP</th>
              <th className="num">Discount</th>
              <th className="num">GST</th>
              <th className="num">Amount</th>
            </tr>
          </thead>
          <tbody>
            {rows.map((l, i) => (
              <tr key={`${l.saleId}-${l.batchNo}-${i}`}>
                <td>{dateTime(l.invoiceDate)}<br /><small style={{ color: 'var(--muted)' }}>{l.invoiceNo}</small></td>
                <td>{l.supplierName}</td>
                <td>{l.medicineName}</td>
                <td>{l.batchNo}</td>
                <td>{date(l.expiryDate)}</td>
                <td>{l.hsn}</td>
                <td className="num">{l.qty}</td>
                <td className="num">{money(l.mrp)}</td>
                <td className="num">{discountLabel(l)}</td>
                <td className="num">{Number(l.gstPercent || 0)}%</td>
                <td className="num">{money(l.amount)}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      {!loading && rows.length === 0 && (
        <Empty>{data?.lines?.length ? 'No medicine matches this search.' : 'No medicines were sold for the selected suppliers in this period.'}</Empty>
      )}
      <div style={{ marginTop: 18 }}><PoweredBy /></div>
    </>
  );
}

/** Dropdown with a checkbox per supplier. Nothing ticked = all suppliers. */
function SupplierPicker({ suppliers, selected, onChange }) {
  const [open, setOpen] = useState(false);
  const [term, setTerm] = useState('');
  const box = useRef(null);

  useEffect(() => {
    if (!open) return undefined;
    const close = (e) => { if (box.current && !box.current.contains(e.target)) setOpen(false); };
    const esc = (e) => { if (e.key === 'Escape') setOpen(false); };
    document.addEventListener('mousedown', close);
    document.addEventListener('keydown', esc);
    return () => { document.removeEventListener('mousedown', close); document.removeEventListener('keydown', esc); };
  }, [open]);

  const options = useMemo(() => [...suppliers.map((s) => ({ id: s.id, name: s.name, inactive: s.active === false })),
    { id: NO_SUPPLIER, name: 'No supplier (opening stock)' }], [suppliers]);
  const shown = options.filter((o) => !term.trim() || (o.name || '').toLowerCase().includes(term.trim().toLowerCase()));
  const toggle = (id) => onChange(selected.includes(id) ? selected.filter((x) => x !== id) : [...selected, id]);

  const label = selected.length === 0
    ? 'All suppliers'
    : selected.length === 1
      ? options.find((o) => o.id === selected[0])?.name || '1 supplier'
      : `${selected.length} suppliers selected`;

  return (
    <div ref={box} style={{ position: 'relative', minWidth: 300 }}>
      <button type="button" onClick={() => setOpen((o) => !o)} aria-expanded={open}
        style={{ width: '100%', textAlign: 'left', display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: 8,
          padding: '9px 12px', border: '1px solid var(--line, #d9dfdc)', borderRadius: 8, background: 'var(--surface, #fff)', cursor: 'pointer', font: 'inherit' }}>
        <span style={{ overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>{label}</span>
        <span aria-hidden="true">▾</span>
      </button>
      {open && (
        <div role="listbox" aria-multiselectable="true"
          style={{ position: 'absolute', zIndex: 20, top: 'calc(100% + 4px)', left: 0, width: 'max(100%, 360px)', background: 'var(--surface, #fff)',
            border: '1px solid var(--line, #d9dfdc)', borderRadius: 10, boxShadow: '0 10px 30px rgba(0,0,0,.12)', padding: 10 }}>
          <input autoFocus placeholder="Search supplier" value={term} onChange={(e) => setTerm(e.target.value)} style={{ width: '100%', marginBottom: 8 }} />
          <div className="row" style={{ gap: 12, marginBottom: 6 }}>
            <button type="button" className="link" onClick={() => onChange(options.map((o) => o.id))}>Select all</button>
            <button type="button" className="link" onClick={() => onChange([])}>Clear (all suppliers)</button>
          </div>
          <div style={{ maxHeight: 280, overflowY: 'auto' }}>
            {shown.map((o) => (
              <label key={o.id}
                style={{ display: 'flex', flexDirection: 'row', alignItems: 'center', gap: 10, padding: '7px 6px', margin: 0,
                  cursor: 'pointer', borderRadius: 6, fontWeight: 500, textTransform: 'none',
                  background: selected.includes(o.id) ? 'var(--green-bg, #e8f4ee)' : 'transparent' }}>
                <input type="checkbox" checked={selected.includes(o.id)} onChange={() => toggle(o.id)}
                  style={{ width: 16, height: 16, minWidth: 16, flex: '0 0 auto', margin: 0, padding: 0, accentColor: 'var(--primary, #1f7a5a)' }} />
                <span style={{ flex: 1, textAlign: 'left' }}>{o.name}{o.inactive ? <small style={{ color: 'var(--muted)' }}> · inactive</small> : null}</span>
              </label>
            ))}
            {shown.length === 0 && <div style={{ color: 'var(--muted)', padding: 6 }}>No supplier found.</div>}
          </div>
        </div>
      )}
    </div>
  );
}

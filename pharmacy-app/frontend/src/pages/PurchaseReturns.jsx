import { useEffect, useMemo, useState } from 'react';
import api, { errMsg } from '../api';
import { date, money } from '../fmt';
import { Modal } from '../components/ui';
import './AuditRuns.css';

const todayStr = () => new Date().toISOString().slice(0, 10);

export default function PurchaseReturns() {
  const [rows, setRows] = useState([]);
  const [suppliers, setSuppliers] = useState([]);
  const [batches, setBatches] = useState([]);
  const [open, setOpen] = useState(false);
  const [supplierId, setSupplierId] = useState('');
  const [returnDate, setReturnDate] = useState(todayStr());
  const [creditNoteNo, setCreditNoteNo] = useState('');
  const [reason, setReason] = useState('');
  const [q, setQ] = useState('');
  const [items, setItems] = useState([]);
  const [error, setError] = useState('');
  const [msg, setMsg] = useState('');
  const [busy, setBusy] = useState(false);

  const load = () => api.get('/purchase-returns').then((r) => setRows(r.data || [])).catch((e) => setError(errMsg(e)));
  useEffect(() => {
    load();
    api.get('/suppliers').then((r) => setSuppliers(r.data || [])).catch(() => {});
  }, []);
  const openForm = () => {
    setOpen(true); setItems([]); setReason(''); setCreditNoteNo(''); setError('');
    if (!batches.length) api.get('/inventory/batches').then((r) => setBatches((r.data || []).filter((b) => b.qtyAvailable > 0))).catch((e) => setError(errMsg(e)));
  };
  const matches = useMemo(() => {
    const t = q.trim().toLowerCase();
    if (!t) return [];
    return batches.filter((b) => `${b.medicineName} ${b.batchNo}`.toLowerCase().includes(t) && !items.some((i) => i.batchId === b.id)).slice(0, 8);
  }, [q, batches, items]);

  const save = async () => {
    setBusy(true); setError('');
    try {
      await api.post('/purchase-returns', {
        supplierId, returnDate, creditNoteNo, reason,
        items: items.map((i) => ({ batchId: i.batchId, qty: Number(i.qty) })),
      });
      setOpen(false); setMsg('Return saved and stock reduced.'); load();
    } catch (e) { setError(errMsg(e)); } finally { setBusy(false); }
  };
  const setCredit = async (r) => {
    const no = window.prompt('Credit note number from the supplier');
    if (!no) return;
    try { await api.patch(`/purchase-returns/${r.id}/credit-note`, { creditNoteNo: no }); load(); } catch (e) { setError(errMsg(e)); }
  };
  const valid = supplierId && reason.trim() && items.length && items.every((i) => Number(i.qty) > 0 && Number(i.qty) <= i.max);

  return (
    <div>
      <div className="au-head"><div className="muted">Send damaged, expired or wrong stock back to a supplier. Stock goes down and the supplier balance reduces.</div>
        <button className="btn" onClick={openForm}>New purchase return</button></div>
      {error && !open && <div className="err">{error}</div>}
      {msg && <div className="ok">{msg}</div>}
      <table className="tbl">
        <thead><tr><th>Return</th><th>Date</th><th>Supplier</th><th>Items</th><th>Amount</th><th>Credit note</th></tr></thead>
        <tbody>
          {rows.map((r) => (
            <tr key={r.id}><td><strong>{r.returnNo}</strong><br /><small className="muted">{r.reason}</small></td><td>{date(r.returnDate)}</td><td>{r.supplierName}</td>
              <td>{(r.items || []).map((i) => `${i.medicineName} (${i.qty})`).join(', ')}</td><td>{money(r.total)}</td>
              <td>{r.creditNoteNo || <button className="btn ghost sm" onClick={() => setCredit(r)}>Add credit note</button>}</td></tr>
          ))}
          {rows.length === 0 && <tr><td colSpan={6} className="muted">No purchase returns yet.</td></tr>}
        </tbody>
      </table>
      {open && (
        <Modal title="New purchase return" wide scrollable onClose={() => setOpen(false)}>
          {error && <div className="err">{error}</div>}
          <div className="au-form" style={{ display: 'flex', flexWrap: 'wrap', gap: 12, marginBottom: 12 }}>
            <label>Supplier<select value={supplierId} onChange={(e) => setSupplierId(e.target.value)}><option value="">Choose</option>{suppliers.map((s) => <option key={s.id} value={s.id}>{s.name}</option>)}</select></label>
            <label>Return date<input type="date" value={returnDate} max={todayStr()} onChange={(e) => setReturnDate(e.target.value)} /></label>
            <label>Credit note no. (optional)<input value={creditNoteNo} onChange={(e) => setCreditNoteNo(e.target.value)} /></label>
            <label style={{ flex: 1 }}>Reason<input value={reason} onChange={(e) => setReason(e.target.value)} placeholder="Expired, damaged, wrong item" /></label>
          </div>
          <input placeholder="Search medicine or batch to add" value={q} onChange={(e) => setQ(e.target.value)} style={{ width: '100%' }} />
          {matches.map((b) => (
            <div key={b.id} className="au-item" style={{ gridTemplateColumns: '1fr 110px 90px', cursor: 'pointer' }}
              onClick={() => { setItems([...items, { batchId: b.id, name: b.medicineName, batchNo: b.batchNo, max: b.qtyAvailable, qty: 1 }]); setQ(''); }}>
              <span>{b.medicineName} · batch {b.batchNo}</span><span>Exp {date(b.expiryDate)}</span><span>{b.qtyAvailable} in stock</span></div>
          ))}
          <table className="tbl" style={{ marginTop: 12 }}>
            <thead><tr><th>Medicine</th><th>Batch</th><th>In stock</th><th>Return qty</th><th /></tr></thead>
            <tbody>
              {items.map((i, n) => (
                <tr key={i.batchId}><td>{i.name}</td><td>{i.batchNo}</td><td>{i.max}</td>
                  <td><input type="number" min="1" max={i.max} value={i.qty} style={{ width: 90 }} onChange={(e) => setItems(items.map((x, k) => (k === n ? { ...x, qty: e.target.value } : x)))} /></td>
                  <td><button className="btn ghost sm" onClick={() => setItems(items.filter((_, k) => k !== n))}>Remove</button></td></tr>
              ))}
            </tbody>
          </table>
          <div className="row" style={{ justifyContent: 'flex-end', marginTop: 12 }}>
            <button className="btn ghost" onClick={() => setOpen(false)}>Cancel</button>
            <button className="btn" disabled={!valid || busy} onClick={save}>{busy ? 'Saving' : 'Save return'}</button>
          </div>
        </Modal>
      )}
    </div>
  );
}

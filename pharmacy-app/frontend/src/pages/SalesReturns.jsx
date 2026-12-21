import { useEffect, useState } from 'react';
import api, { errMsg } from '../api';
import { date, dateTime, money } from '../fmt';
import { Modal } from '../components/ui';
import './AuditRuns.css';

const todayStr = () => new Date().toISOString().slice(0, 10);

export default function SalesReturns() {
  const [rows, setRows] = useState([]);
  const [open, setOpen] = useState(false);
  const [day, setDay] = useState(todayStr());
  const [sales, setSales] = useState([]);
  const [sale, setSale] = useState(null);
  const [qty, setQty] = useState({});
  const [reason, setReason] = useState('');
  const [refundMode, setRefundMode] = useState('CASH');
  const [error, setError] = useState('');
  const [msg, setMsg] = useState('');
  const [busy, setBusy] = useState(false);

  const load = () => api.get('/sales-returns').then((r) => setRows(r.data || [])).catch((e) => setError(errMsg(e)));
  useEffect(() => { load(); }, []);
  useEffect(() => {
    if (!open) return;
    api.get('/sales', { params: { from: day, to: day, limit: 200 } })
      .then((r) => setSales((r.data || []).filter((s) => s.status === 'COMPLETED'))).catch((e) => setError(errMsg(e)));
  }, [open, day]);

  const save = async () => {
    setBusy(true); setError('');
    try {
      await api.post('/sales-returns', {
        saleId: sale.id, returnDate: todayStr(), reason, refundMode,
        items: Object.entries(qty).filter(([, v]) => Number(v) > 0).map(([batchId, v]) => ({ batchId, qty: Number(v) })),
      });
      setOpen(false); setSale(null); setQty({}); setReason(''); setMsg('Return saved and stock added back.'); load();
    } catch (e) { setError(errMsg(e)); } finally { setBusy(false); }
  };
  const any = Object.values(qty).some((v) => Number(v) > 0);

  return (
    <div>
      <div className="au-head"><div className="muted">Take medicine back from a customer against an original bill. Stock goes back up.</div>
        <button className="btn" onClick={() => { setOpen(true); setError(''); }}>New sales return</button></div>
      {error && !open && <div className="err">{error}</div>}
      {msg && <div className="ok">{msg}</div>}
      <table className="tbl">
        <thead><tr><th>Return</th><th>Date</th><th>Bill</th><th>Items</th><th>Refund</th><th>Amount</th></tr></thead>
        <tbody>
          {rows.map((r) => (
            <tr key={r.id}><td><strong>{r.returnNo}</strong><br /><small className="muted">{r.reason}</small></td><td>{date(r.returnDate)}</td><td>{r.invoiceNo}</td>
              <td>{(r.items || []).map((i) => `${i.medicineName} (${i.qty})`).join(', ')}</td><td>{r.refundMode}</td><td>{money(r.total)}</td></tr>
          ))}
          {rows.length === 0 && <tr><td colSpan={6} className="muted">No sales returns yet.</td></tr>}
        </tbody>
      </table>
      {open && (
        <Modal title="New sales return" wide scrollable onClose={() => setOpen(false)}>
          {error && <div className="err">{error}</div>}
          <label>Bill date <input type="date" value={day} max={todayStr()} onChange={(e) => { setDay(e.target.value); setSale(null); setQty({}); }} /></label>
          {!sale && (
            <div style={{ marginTop: 10 }}>
              {sales.length === 0 && <div className="empty">No bills on this date.</div>}
              {sales.map((s) => (
                <div key={s.id} className="au-item" style={{ gridTemplateColumns: '1fr 1fr 110px', cursor: 'pointer' }} onClick={() => { setSale(s); setQty({}); }}>
                  <strong>{s.invoiceNo}</strong><span>{dateTime(s.invoiceDate)} {s.customerName ? `· ${s.customerName}` : ''}</span><span>{money(s.grandTotal)}</span></div>
              ))}
            </div>
          )}
          {sale && (
            <>
              <p style={{ marginTop: 12 }}><strong>{sale.invoiceNo}</strong> <button className="btn ghost sm" onClick={() => setSale(null)}>Choose another bill</button></p>
              <table className="tbl"><thead><tr><th>Medicine</th><th>Batch</th><th>Sold</th><th>Return qty</th></tr></thead>
                <tbody>{(sale.items || []).map((i, idx) => (
                  <tr key={i.batchId || `manual-${idx}`}><td>{i.name}{i.itemSource === 'MANUAL' && <small style={{ color: 'var(--muted)' }}> · manual item</small>}</td><td>{i.batchNo}</td><td>{i.qty}</td>
                    <td>{i.itemSource === 'MANUAL' || !i.batchId
                      ? <small style={{ color: 'var(--muted)' }}>Not returnable (not in stock)</small>
                      : <input type="number" min="0" max={i.qty} style={{ width: 90 }} value={qty[i.batchId] ?? ''} onChange={(e) => setQty({ ...qty, [i.batchId]: e.target.value })} />}</td></tr>
                ))}</tbody></table>
              <div className="au-flt" style={{ marginTop: 12 }}>
                <input placeholder="Reason" value={reason} onChange={(e) => setReason(e.target.value)} style={{ flex: 1 }} />
                <select value={refundMode} onChange={(e) => setRefundMode(e.target.value)}><option>CASH</option><option>UPI</option><option>CARD</option><option>CREDIT</option></select>
              </div>
              <div className="row" style={{ justifyContent: 'flex-end' }}>
                <button className="btn ghost" onClick={() => setOpen(false)}>Cancel</button>
                <button className="btn" disabled={!any || !reason.trim() || busy} onClick={save}>{busy ? 'Saving' : 'Save return'}</button>
              </div>
            </>
          )}
        </Modal>
      )}
    </div>
  );
}

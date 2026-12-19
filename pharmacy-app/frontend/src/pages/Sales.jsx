import { useEffect, useState } from 'react';
import api, { errMsg } from '../api';
import { useAuth } from '../auth';
import { dateTime, money } from '../fmt';
import Invoice from '../components/Invoice';
import { Empty } from '../components/ui';

export default function Sales() {
  const { hasRole } = useAuth();
  const [rows, setRows] = useState([]);
  const [open, setOpen] = useState(null);
  const [msg, setMsg] = useState(null);
  const [mobileSearch, setMobileSearch] = useState('');
  const load = (mobileNo = '') => api.get('/sales', {
    params: mobileNo.trim() ? { mobileNo: mobileNo.trim() } : {},
  }).then((r) => setRows(r.data));
  useEffect(() => {
    const timer = setTimeout(() => load(mobileSearch), 250);
    return () => clearTimeout(timer);
  }, [mobileSearch]);

  const cancel = async (s) => {
    const reason = window.prompt(`Why are you cancelling ${s.invoiceNo}? Stock will be returned to the same batches.`);
    if (!reason) return;
    try { await api.post(`/sales/${s.id}/cancel`, { reason }); setMsg({ ok: true, t: `${s.invoiceNo} cancelled` }); load(mobileSearch); }
    catch (e) { setMsg({ ok: false, t: errMsg(e) }); }
  };

  return (
    <>
      <div className="head">
        <h1>Sale invoices</h1>
        <label className="f" style={{ maxWidth: 280 }}>
          Search by mobile no.
          <input type="search" value={mobileSearch} onChange={(e) => setMobileSearch(e.target.value)}
            placeholder="Enter customer mobile number" />
        </label>
      </div>
      {msg && <div className={`alert ${msg.ok ? 'ok' : 'err'}`}>{msg.t}</div>}
      <div className="scroll">
        <table className="tbl">
          <thead><tr><th>Invoice</th><th>Date</th><th>Customer</th><th>Mobile no.</th><th>Payment</th><th className="num">Total</th><th>Status</th><th /></tr></thead>
          <tbody>
            {rows.map((s) => (
              <tr key={s.id}>
                <td>{s.invoiceNo}</td><td>{dateTime(s.invoiceDate)}</td><td>{s.customerName || 'Walk-in'}</td><td>{s.customerPhone || '—'}</td><td>{s.paymentMode}</td>
                <td className="num">{money(s.grandTotal)}</td><td><span className={`badge ${s.status}`}>{s.status === 'COMPLETED' ? 'Completed' : 'Cancelled'}</span></td>
                <td className="row">
                  <button className="link" onClick={() => setOpen(s)}>View</button>
                  {s.status === 'COMPLETED' && hasRole('ADMIN', 'MANAGER', 'PHARMACIST') && <button className="link" onClick={() => cancel(s)}>Cancel</button>}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
        {!rows.length && <Empty>{mobileSearch.trim()
          ? 'No invoices match this mobile number.'
          : 'No invoices yet. Create the first one from Generate Invoice.'}</Empty>}
      </div>
      {open && <Invoice sale={open} onClose={() => setOpen(null)} />}
    </>
  );
}

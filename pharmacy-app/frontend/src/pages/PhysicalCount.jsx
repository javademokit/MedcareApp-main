import { useEffect, useState } from 'react';
import api, { errMsg } from '../api';
import { date, dateTime } from '../fmt';
import './AuditRuns.css';

const todayStr = () => new Date().toISOString().slice(0, 10);

export default function PhysicalCount() {
  const [q, setQ] = useState('');
  const [page, setPage] = useState(0);
  const [sheet, setSheet] = useState({ rows: [], total: 0 });
  const [counted, setCounted] = useState({});
  const [countDate, setCountDate] = useState(todayStr());
  const [notes, setNotes] = useState('');
  const [past, setPast] = useState([]);
  const [error, setError] = useState('');
  const [msg, setMsg] = useState('');
  const [busy, setBusy] = useState(false);
  const size = 50;

  const loadPast = () => api.get('/physical-counts').then((r) => setPast(r.data || [])).catch(() => {});
  useEffect(() => { loadPast(); }, []);
  useEffect(() => { setPage(0); }, [q]);
  useEffect(() => {
    api.get('/physical-counts/sheet', { params: { q, page, pageSize: size } }).then((r) => setSheet(r.data)).catch((e) => setError(errMsg(e)));
  }, [q, page]);

  const entered = Object.entries(counted).filter(([, v]) => v !== '' && Number(v) >= 0);
  const save = async () => {
    setBusy(true); setError('');
    try {
      await api.post('/physical-counts', { countDate, notes, lines: entered.map(([batchId, v]) => ({ batchId, countedQty: Number(v) })) });
      setCounted({}); setNotes(''); setMsg('Count saved. The next audit that covers this date will compare it with system stock.'); loadPast();
    } catch (e) { setError(errMsg(e)); } finally { setBusy(false); }
  };
  const pages = Math.max(1, Math.ceil((sheet.total || 0) / size));

  return (
    <div>
      <div className="au-head"><div className="muted">Count the shelves and enter the quantity you find in loose units. Only batches you fill in are saved.</div>
        <div className="au-actions"><label>Count date <input type="date" value={countDate} max={todayStr()} onChange={(e) => setCountDate(e.target.value)} /></label>
          <button className="btn" disabled={!entered.length || busy} onClick={save}>{busy ? 'Saving' : `Save count (${entered.length})`}</button></div></div>
      {error && <div className="err">{error}</div>}
      {msg && <div className="ok">{msg}</div>}
      <div className="au-flt"><input placeholder="Search medicine or batch" value={q} onChange={(e) => setQ(e.target.value)} style={{ minWidth: 260 }} />
        <input placeholder="Notes (optional)" value={notes} onChange={(e) => setNotes(e.target.value)} style={{ minWidth: 260 }} /></div>
      <table className="tbl">
        <thead><tr><th>Medicine</th><th>Batch</th><th>Expiry</th><th>System stock</th><th>Counted</th></tr></thead>
        <tbody>
          {(sheet.rows || []).map((r) => (
            <tr key={r.batchId}><td>{r.medicineName}</td><td>{r.batchNo}</td><td>{date(r.expiryDate)}</td><td>{r.systemQty}</td>
              <td><input type="number" min="0" style={{ width: 100 }} value={counted[r.batchId] ?? ''} onChange={(e) => setCounted({ ...counted, [r.batchId]: e.target.value })} />
                {counted[r.batchId] !== undefined && counted[r.batchId] !== '' && Number(counted[r.batchId]) !== r.systemQty && <small style={{ color: '#b3261e', marginLeft: 8 }}>{Number(counted[r.batchId]) - r.systemQty > 0 ? '+' : ''}{Number(counted[r.batchId]) - r.systemQty}</small>}</td></tr>
          ))}
          {(sheet.rows || []).length === 0 && <tr><td colSpan={5} className="muted">No batches found.</td></tr>}
        </tbody>
      </table>
      <div className="row pager" style={{ justifyContent: 'center', marginTop: 10 }}>
        <button className="btn ghost sm" disabled={page === 0} onClick={() => setPage(page - 1)}>Previous</button>
        <span className="muted">Page {page + 1} of {pages}</span>
        <button className="btn ghost sm" disabled={page + 1 >= pages} onClick={() => setPage(page + 1)}>Next</button>
      </div>
      {past.length > 0 && (
        <>
          <h3 style={{ marginTop: 22 }}>Earlier counts</h3>
          {past.map((p) => <div key={p.id} className="muted">{date(p.countDate)} · {(p.lines || []).length} batches · saved {dateTime(p.createdAt)}{p.notes ? ` · ${p.notes}` : ''}</div>)}
        </>
      )}
    </div>
  );
}

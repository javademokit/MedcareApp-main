import { useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import api, { errMsg } from '../api';
import { dateTime, date } from '../fmt';
import './AuditRuns.css';

const lastMonth = () => {
  const d = new Date();
  d.setMonth(d.getMonth() - 1);
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}`;
};

export default function AuditRuns() {
  const nav = useNavigate();
  const [runs, setRuns] = useState([]);
  const [suppliers, setSuppliers] = useState([]);
  const [show, setShow] = useState(false);
  const [type, setType] = useState('MONTHLY');
  const [month, setMonth] = useState(lastMonth());
  const [from, setFrom] = useState('');
  const [to, setTo] = useState('');
  const [picked, setPicked] = useState([]);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');

  const load = () => api.get('/audit-runs').then((r) => setRuns(r.data || [])).catch((e) => setError(errMsg(e)));
  useEffect(() => {
    load();
    api.get('/suppliers').then((r) => setSuppliers(r.data || [])).catch(() => {});
    const t = setInterval(load, 5000);
    return () => clearInterval(t);
  }, []);

  const toggle = (id) => setPicked((p) => (p.includes(id) ? p.filter((x) => x !== id) : [...p, id]));

  const start = async () => {
    setBusy(true); setError('');
    try {
      const body = { type, supplierIds: picked };
      if (type === 'MONTHLY') body.month = month; else { body.fromDate = from; body.toDate = to; }
      const { data } = await api.post('/audit-runs', body);
      nav(`/audit/${data.id}`);
    } catch (e) { setError(errMsg(e)); } finally { setBusy(false); }
  };

  return (
    <div>
      <div className="au-head">
        <div className="muted">Check every purchase, sale and stock movement for a period, then approve and lock it.</div>
        <button className="btn" onClick={() => setShow((s) => !s)}>{show ? 'Close' : 'New audit'}</button>
      </div>
      {error && <div className="err">{error}</div>}
      {show && (
        <div className="au-new">
          <div className="au-form">
            <label>Audit type
              <select value={type} onChange={(e) => setType(e.target.value)}>
                <option value="MONTHLY">Monthly</option>
                <option value="CUSTOM">Early or custom dates</option>
              </select>
            </label>
            {type === 'MONTHLY'
              ? <label>Month<input type="month" value={month} onChange={(e) => setMonth(e.target.value)} /></label>
              : (<>
                <label>From<input type="date" value={from} onChange={(e) => setFrom(e.target.value)} /></label>
                <label>To<input type="date" value={to} onChange={(e) => setTo(e.target.value)} /></label>
              </>)}
            <button className="btn" disabled={busy || (type === 'CUSTOM' && (!from || !to))} onClick={start}>{busy ? 'Starting' : 'Run audit'}</button>
          </div>
          <div>
            <div className="muted" style={{ marginBottom: 6 }}>Suppliers {picked.length ? `(${picked.length} selected)` : '(all suppliers)'}</div>
            <div className="au-sup">
              {suppliers.map((s) => <button key={s.id} type="button" className={picked.includes(s.id) ? 'on' : ''} onClick={() => toggle(s.id)}>{s.name}</button>)}
            </div>
          </div>
        </div>
      )}
      {runs.length === 0 && <div className="empty">No audits yet. Choose New audit to run the first one.</div>}
      {runs.map((r) => (
        <div key={r.id} className="au-run" onClick={() => nav(`/audit/${r.id}`)}>
          <div><strong>{r.runNo}</strong><small>{r.type === 'MONTHLY' ? 'Monthly' : 'Custom'} by {r.createdBy}</small></div>
          <div>{date(r.fromDate)} to {date(r.toDate)}<small>{dateTime(r.createdAt)}</small></div>
          <div><span className={`au-st ${r.status}`}>{r.status === 'RUNNING' ? (r.progress || 'Running') : r.status}</span></div>
          <div title="High"><span className="au-sev high">{r.summary?.high ?? '-'}</span> high</div>
          <div title="Medium"><span className="au-sev medium">{r.summary?.medium ?? '-'}</span> med</div>
          <div title="Low"><span className="au-sev low">{r.summary?.low ?? '-'}</span> low</div>
          <div className="muted">{r.rerunCount ? `Re-run ${r.rerunCount}x` : ''}</div>
        </div>
      ))}
    </div>
  );
}

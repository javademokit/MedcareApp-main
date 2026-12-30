import { useCallback, useEffect, useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import api, { errorText } from '../../api.js';
import { attempt, day, rupees, todayIso } from '../../money.jsx';
import { monthName, PAY_MODES } from './Salary.jsx';
import StaffForm from './StaffForm.jsx';

export default function StaffMember() {
  const { id } = useParams();
  const go = useNavigate();
  const [s, setS] = useState(null);
  const [paid, setPaid] = useState([]);
  const [leaving, setLeaving] = useState(null);
  const [error, setError] = useState('');
  const [msg, setMsg] = useState('');
  const [busy, setBusy] = useState(false);
  const load = useCallback(() => Promise.all([api.get(`/staff/${id}`), api.get(`/staff/${id}/salary`)]).then(([a, b]) => { setS(a.data); setPaid(b.data); }).catch((e) => setError(errorText(e))), [id]);
  useEffect(() => { load(); }, [load]);
  if (!s) return <div className="page"><h1>Staff member</h1>{error ? <p className="error">{error}</p> : <p className="muted">Loading…</p>}</div>;
  const act = (work, text) => attempt({ setBusy, setError, setMsg }, async () => { await work(); await load(); setLeaving(null); window.scrollTo(0, 0); return text; }, errorText);
  const remove = () => { if (window.confirm(`Delete ${s.name} and their attendance? This cannot be undone.`)) attempt({ setBusy, setError, setMsg }, async () => { await api.delete(`/staff/${id}`); go('/staff'); }, errorText); };
  return (
    <div className="page">
      <Link to="/staff">Back to teachers and staff</Link>
      <div className="page-head"><div><h1>{s.name}{s.leftOn && <span className="pill plain">Left {day(s.leftOn)}</span>}</h1><p className="muted">{s.staffNo}, {s.designation}. Joined {day(s.joinedOn)}.{s.leftReason && ` Left: ${s.leftReason}`}</p></div>
        <div className="row">{s.leftOn ? <button className="btn ghost sm" disabled={busy} onClick={() => act(() => api.post(`/staff/${id}/undo-leave`), 'Back on the staff.')}>Undo leaving</button> : <button className="btn ghost sm" onClick={() => setLeaving(leaving ? null : { date: todayIso(), reason: '' })}>Mark as leaving</button>}
          {!paid.length && <button className="link danger" disabled={busy} onClick={remove}>Delete</button>}</div></div>
      {msg && <p className="ok-text" role="status">{msg}</p>}{error && <p className="error" role="alert">{error}</p>}
      {leaving && <section className="card callout"><h2>{s.name} is leaving</h2><div className="fields"><label>Last day<input type="date" value={leaving.date} onChange={(e) => setLeaving({ ...leaving, date: e.target.value })} /></label><label>Reason<input value={leaving.reason} onChange={(e) => setLeaving({ ...leaving, reason: e.target.value })} /></label></div>
        <p className="muted">The last month’s salary is worked out up to the last day.</p><div className="row"><button className="btn" disabled={busy || !leaving.reason.trim()} onClick={() => act(() => api.post(`/staff/${id}/leave`, leaving), 'Marked as left.')}>Save</button></div></section>}
      <section className="card"><h2>Details and salary</h2>
        <StaffForm key={`${s.leftOn}${s.salaryHistory.length}`} start={s} busy={busy} label="Save changes" onSave={(body) => act(() => api.put(`/staff/${id}`, body), 'Saved.')} />
        <p className="muted">A new salary applies to every month that is not paid yet. Paid months stay as they are.</p></section>
      <section className="card"><h2>Salary paid</h2>
        <table><thead><tr><th>Month</th><th>Payslip no.</th><th>Paid on</th><th>Paid by</th><th className="num">Take-home</th></tr></thead>
          <tbody>{paid.map((p) => <tr key={p.id}><td><Link to={`/payslip/${p.month}/${id}`}>{monthName(p.month)}</Link></td><td>{p.slipNo}</td><td>{day(p.paidOn)}</td><td>{PAY_MODES[p.mode]} {p.reference}</td><td className="num">{rupees(p.net)}</td></tr>)}{!paid.length && <tr><td colSpan="5" className="muted">No salary paid yet. Pay it in <Link to="/staff?tab=salary">Salary</Link>.</td></tr>}</tbody></table>
        {s.salaryHistory.length > 0 && <details><summary>Salary changes</summary><ul className="history">{[...s.salaryHistory].reverse().map((h, i) => <li key={i}>{day(h.at)}: {rupees(h.gross)} a month, deductions {rupees(h.deductions)}</li>)}</ul></details>}</section>
    </div>
  );
}

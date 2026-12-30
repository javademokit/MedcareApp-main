import { useCallback, useEffect, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import api, { errorText } from '../../api.js';
import useLive from '../../live.js';
import { attempt, day, rupees, todayIso } from '../../money.jsx';

export const PAY_MODES = { BANK: 'Bank transfer', UPI: 'UPI', CASH: 'Cash', CHEQUE: 'Cheque' };
export const monthName = (m) => new Date(`${m}-01T00:00:00`).toLocaleDateString('en-IN', { month: 'long', year: 'numeric' });

export default function Salary() {
  const [params, setParams] = useSearchParams();
  const month = params.get('month') || todayIso().slice(0, 7);
  const [data, setData] = useState(null);
  const [chosen, setChosen] = useState([]);
  const [edit, setEdit] = useState(null);
  const [pay, setPay] = useState({ date: todayIso(), mode: 'BANK', reference: '' });
  const [error, setError] = useState('');
  const [msg, setMsg] = useState('');
  const [busy, setBusy] = useState(false);
  const load = useCallback(() => api.get('/salary', { params: { month } }).then((r) => setData(r.data)).catch((e) => setError(errorText(e))), [month]);
  useEffect(() => { setData(null); setChosen([]); setEdit(null); setError(''); setMsg(''); load(); }, [load]);
  useLive((c) => { if (c.type === 'staff') load(); });
  const act = (work, text) => attempt({ setBusy, setError, setMsg }, async () => { await work(); await load(); return text; }, errorText);

  const canPay = (p) => !p.paid && p.net > 0;
  const open = (data?.rows || []).map((r) => r.slip).filter(canPay);
  const picked = open.filter((p) => chosen.includes(p.staffId));
  const total = picked.reduce((n, p) => n + p.net, 0);
  const toggle = (id) => setChosen(chosen.includes(id) ? chosen.filter((x) => x !== id) : [...chosen, id]);
  const send = async () => {
    if (!window.confirm(`Record ${rupees(total)} as paid to ${picked.length} ${picked.length === 1 ? 'person' : 'people'} for ${monthName(month)}?`)) return;
    if (await act(() => api.post('/salary/pay', { ...pay, month, staffIds: picked.map((p) => p.staffId), expected: total }), `${rupees(total)} recorded as paid.`)) { setChosen([]); setPay({ ...pay, reference: '' }); }
  };
  const cancel = (p) => { const reason = window.prompt(`Reason for cancelling the salary payment of ${p.staffName}`); if (reason) act(() => api.post('/salary/cancel', { month, staffId: p.staffId, reason }), 'Payment cancelled. The salary is open again.'); };
  const saveEdit = async () => { if (await act(() => api.put('/salary/adjust', { month, staffId: edit.staffId, unpaidDays: edit.unpaidDays === '' ? null : Number(edit.unpaidDays), bonus: Number(edit.bonus || 0), otherDeduction: Number(edit.otherDeduction || 0), note: edit.note }), 'Saved.')) setEdit(null); };

  return (
    <>
      <div className="card"><div className="row"><label className="inline">Month<input type="month" max={todayIso().slice(0, 7)} value={month} onChange={(e) => /^\d{4}-\d{2}$/.test(e.target.value) && setParams({ tab: 'salary', month: e.target.value })} /></label></div></div>
      {msg && <p className="ok-text" role="status">{msg}</p>}{error && <p className="error" role="alert">{error}</p>}
      {!data && !error && <p className="muted">Loading…</p>}
      {data && <>
        <div className="kpis">
          <div className="kpi"><small>Salary for {monthName(month)}</small><strong>{rupees(data.net)}</strong><span>After deductions</span></div>
          <div className="kpi"><small>Paid</small><strong>{rupees(data.paid)}</strong></div>
          <div className={`kpi${data.left ? ' alert' : ''}`}><small>Still to pay</small><strong>{rupees(data.left)}</strong><span>{data.waiting} {data.waiting === 1 ? 'person' : 'people'}</span></div>
        </div>
        {edit && <section className="card callout"><h2>Adjust {edit.name}, {monthName(month)}</h2>
          <div className="fields"><label>Unpaid days<input type="number" min="0" max="31" step="0.5" value={edit.unpaidDays} placeholder={`${edit.fromAttendance} from attendance`} onChange={(e) => setEdit({ ...edit, unpaidDays: e.target.value })} /></label>
            <label>Bonus or arrears (₹)<input type="number" min="0" step="1" value={edit.bonus} onChange={(e) => setEdit({ ...edit, bonus: e.target.value })} /></label>
            <label>Other deduction (₹)<input type="number" min="0" step="1" value={edit.otherDeduction} onChange={(e) => setEdit({ ...edit, otherDeduction: e.target.value })} /></label>
            <label>Note on the payslip<input value={edit.note} placeholder="Diwali bonus" onChange={(e) => setEdit({ ...edit, note: e.target.value })} /></label></div>
          <p className="muted">Leave unpaid days empty to use the attendance.</p>
          <div className="row"><button className="btn" disabled={busy} onClick={saveEdit}>Save</button><button className="btn ghost" onClick={() => setEdit(null)}>Cancel</button></div></section>}
        <section className="card">
          <table><thead><tr><th><input type="checkbox" aria-label="Choose everyone not paid" disabled={!open.length} checked={open.length > 0 && picked.length === open.length} onChange={(e) => setChosen(e.target.checked ? open.map((p) => p.staffId) : [])} /></th><th>Name</th><th className="num">Salary</th><th className="num">Unpaid days</th><th className="num">Bonus</th><th className="num">Deductions</th><th className="num">Take-home</th><th>Status</th><th /></tr></thead>
            <tbody>{data.rows.map(({ slip: p, markedDays, attendanceUnpaid }) => (
              <tr key={p.staffId}><td>{canPay(p) && <input type="checkbox" aria-label={`Choose ${p.staffName}`} checked={chosen.includes(p.staffId)} onChange={() => toggle(p.staffId)} />}</td>
                <td><Link to={`/staff/${p.staffId}`}>{p.staffName}</Link><br /><small className="muted">{p.designation}</small></td>
                <td className="num">{p.gross ? rupees(p.gross) : <Link to={`/staff/${p.staffId}`}>Set salary</Link>}</td>
                <td className="num">{p.unpaidDays}{!p.paid && <><br /><small className="muted">{p.lopOverride != null ? 'Typed in' : `${markedDays} days marked`}</small></>}{p.daysNotEmployed > 0 && <><br /><small className="muted">{p.daysNotEmployed} days not on staff</small></>}</td>
                <td className="num">{p.bonus ? rupees(p.bonus) : '—'}</td><td className="num">{rupees(p.totalDeductions)}</td><td className={`num${p.net < 0 ? ' low' : ''}`}><strong>{rupees(p.net)}</strong></td>
                <td>{p.paid ? <><span className="pill flush ok">Paid</span><br /><small className="muted">{day(p.paidOn)}</small></> : <span className="pill flush warn">Not paid</span>}</td>
                <td className="num nowrap"><Link to={`/payslip/${month}/${p.staffId}`}>Payslip</Link> {p.paid ? <button className="link danger" disabled={busy} onClick={() => cancel(p)}>Cancel</button> : p.gross > 0 && <button className="link" onClick={() => { setEdit({ staffId: p.staffId, name: p.staffName, fromAttendance: attendanceUnpaid, unpaidDays: p.lopOverride ?? '', bonus: p.bonus || '', otherDeduction: p.otherDeduction || '', note: p.note || '' }); window.scrollTo(0, 0); }}>Adjust</button>}</td></tr>))}
              {!data.rows.length && <tr><td colSpan="9" className="muted">No one was on the staff in this month. <Link to="/staff">Add teachers and staff</Link></td></tr>}</tbody></table>
        </section>
        {open.length > 0 && <section className="card callout"><h2>Record payment</h2>
          <div className="fields"><label>Paid by<select value={pay.mode} onChange={(e) => setPay({ ...pay, mode: e.target.value })}>{Object.entries(PAY_MODES).map(([k, v]) => <option key={k} value={k}>{v}</option>)}</select></label>
            {pay.mode !== 'CASH' && <label>{pay.mode === 'CHEQUE' ? 'Cheque no.' : 'Transaction reference'}<input value={pay.reference} onChange={(e) => setPay({ ...pay, reference: e.target.value })} /></label>}
            <label>Paid on<input type="date" max={todayIso()} value={pay.date} onChange={(e) => setPay({ ...pay, date: e.target.value })} /></label></div>
          <p className="muted">Pay from your bank first, then record it here. The app does not send money.</p>
          <div className="row"><button className="btn" disabled={busy || !picked.length || (pay.mode !== 'CASH' && !pay.reference.trim())} onClick={send}>{picked.length ? `Record ${rupees(total)} for ${picked.length} ${picked.length === 1 ? 'person' : 'people'}` : 'Choose people in the list above'}</button></div></section>}
      </>}
    </>
  );
}

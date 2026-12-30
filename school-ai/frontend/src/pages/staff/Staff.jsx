import { useCallback, useEffect, useState } from 'react';
import { Link, useNavigate, useSearchParams } from 'react-router-dom';
import api, { errorText } from '../../api.js';
import useLive from '../../live.js';
import { attempt, day, rupees, todayIso } from '../../money.jsx';
import Salary from './Salary.jsx';
import StaffForm, { newStaff } from './StaffForm.jsx';

const TABS = [['list', 'Teachers and staff'], ['attendance', 'Attendance'], ['salary', 'Salary']];
const total = (lines) => lines.reduce((n, l) => n + l.amount, 0);

export default function Staff() {
  const [params, setParams] = useSearchParams();
  const tab = params.get('tab') || 'list';
  return (
    <div className="page">
      <h1>Teachers and staff</h1>
      <div className="card"><div className="tabs top" role="tablist">{TABS.map(([id, label]) => <button key={id} role="tab" aria-selected={tab === id} onClick={() => setParams({ tab: id })}>{label}</button>)}</div></div>
      {tab === 'list' && <People />}
      {tab === 'attendance' && <Attendance />}
      {tab === 'salary' && <Salary />}
    </div>
  );
}

function People() {
  const go = useNavigate();
  const [rows, setRows] = useState(null);
  const [adding, setAdding] = useState(false);
  const [q, setQ] = useState('');
  const [kind, setKind] = useState('');
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  const load = useCallback(() => { api.get('/staff').then((r) => setRows(r.data)).catch((e) => setError(errorText(e))); }, []);
  useEffect(load, [load]);
  useLive((c) => { if (c.type === 'staff') load(); });
  const add = (body) => attempt({ setBusy, setError, setMsg: () => {} }, async () => { const r = await api.post('/staff', body); go(`/staff/${r.data.id}`); }, errorText);
  if (!rows) return <section className="card">{error ? <p className="error">{error}</p> : <p className="muted">Loading…</p>}</section>;
  const here = rows.filter((s) => !s.leftOn);
  const shown = rows.filter((s) => (!kind || s.kind === kind) && `${s.name} ${s.staffNo} ${s.designation} ${s.subjects || ''} ${s.phone || ''}`.toLowerCase().includes(q.trim().toLowerCase()));
  return (
    <>
      <div className="kpis">
        <div className="kpi"><small>Teachers</small><strong>{here.filter((s) => s.kind === 'TEACHER').length}</strong></div>
        <div className="kpi"><small>Other staff</small><strong>{here.filter((s) => s.kind !== 'TEACHER').length}</strong></div>
        <div className="kpi"><small>Monthly salary</small><strong>{rupees(here.reduce((n, s) => n + total(s.earnings), 0))}</strong><span>Before deductions</span></div>
      </div>
      {error && <p className="error" role="alert">{error}</p>}
      {adding && <section className="card callout"><h2>Add a teacher or staff member</h2><StaffForm start={newStaff()} busy={busy} onSave={add} onCancel={() => setAdding(false)} label="Add" /></section>}
      <section className="card">
        <div className="row between">
          <div className="row"><input className="search" placeholder="Search name, job, subject or mobile" value={q} onChange={(e) => setQ(e.target.value)} />
            <label className="inline">Show<select value={kind} onChange={(e) => setKind(e.target.value)}><option value="">Everyone</option><option value="TEACHER">Teachers</option><option value="STAFF">Other staff</option></select></label></div>
          {!adding && <button className="btn" onClick={() => setAdding(true)}>Add teacher or staff</button>}
        </div>
        <table><thead><tr><th>No.</th><th>Name</th><th>Job</th><th>Subjects</th><th>Mobile</th><th>Joined</th><th className="num">Monthly salary</th></tr></thead>
          <tbody>{shown.map((s) => <tr key={s.id}><td>{s.staffNo}</td><td><Link to={`/staff/${s.id}`}>{s.name}</Link>{s.leftOn && <span className="pill plain">Left</span>}</td><td>{s.designation}{s.classTeacherOf && <><br /><small className="muted">Class teacher, {s.classTeacherOf}</small></>}</td><td>{s.subjects || '—'}</td><td>{s.phone || '—'}</td><td className="nowrap">{day(s.joinedOn)}</td><td className="num">{s.earnings.length ? rupees(total(s.earnings)) : 'Not set'}</td></tr>)}
            {!shown.length && <tr><td colSpan="7" className="muted">{rows.length ? 'No one matches.' : 'No teachers or staff yet.'}</td></tr>}</tbody></table>
      </section>
    </>
  );
}

const MARKS = [['PRESENT', 'Present'], ['HALF', 'Half day'], ['LEAVE', 'Paid leave'], ['ABSENT', 'Absent']];

function Attendance() {
  const [date, setDate] = useState(todayIso());
  const [rows, setRows] = useState(null);
  const [marks, setMarks] = useState({});
  const [error, setError] = useState('');
  const [msg, setMsg] = useState('');
  const [busy, setBusy] = useState(false);
  useEffect(() => {
    let stale = false;
    setRows(null); setError(''); setMsg('');
    api.get('/staff-attendance', { params: { date } }).then((r) => { if (!stale) { setRows(r.data); setMarks(Object.fromEntries(r.data.filter((x) => x.status).map((x) => [x.staffId, x.status]))); } }).catch((e) => { if (!stale) setError(errorText(e)); });
    return () => { stale = true; };
  }, [date]);
  const save = () => attempt({ setBusy, setError, setMsg }, async () => { const r = await api.post('/staff-attendance', { date, marks }); return `Saved for ${r.data.saved}.`; }, errorText);
  const rest = () => { setMsg(''); setMarks({ ...Object.fromEntries(rows.map((r) => [r.staffId, 'PRESENT'])), ...marks }); };
  return (
    <section className="card">
      <div className="row between"><label className="inline">Date<input type="date" max={todayIso()} value={date} onChange={(e) => e.target.value && setDate(e.target.value)} /></label>{rows?.length > 0 && <button className="btn ghost" onClick={rest}>Mark the rest present</button>}</div>
      {error && <p className="error" role="alert">{error}</p>}
      {!rows && !error && <p className="muted">Loading…</p>}
      {rows && <table><thead><tr><th>No.</th><th>Name</th><th>Job</th><th>Attendance</th></tr></thead>
        <tbody>{rows.map((r) => <tr key={r.staffId}><td>{r.staffNo}</td><td>{r.name}</td><td>{r.designation}</td><td><div className="att" role="group" aria-label={`Attendance of ${r.name}`}>{MARKS.map(([k, label]) => <button key={k} className={k === 'ABSENT' ? 'absent' : ''} aria-pressed={marks[r.staffId] === k} onClick={() => { setMarks({ ...marks, [r.staffId]: k }); setMsg(''); }}>{label}</button>)}</div></td></tr>)}
          {!rows.length && <tr><td colSpan="4" className="muted">No one was on the staff on this day.</td></tr>}</tbody></table>}
      <div className="row"><button className="btn" disabled={busy || !Object.keys(marks).length} onClick={save}>Save attendance</button>{msg && <span className="ok-text" role="status">{msg}</span>}</div>
      <p className="muted">Absent is one unpaid day and a half day is half an unpaid day. Paid leave, holidays and unmarked days do not reduce salary.</p>
    </section>
  );
}

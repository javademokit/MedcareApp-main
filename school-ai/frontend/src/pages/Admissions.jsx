import { useCallback, useEffect, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import api, { errorText } from '../api.js';
import useLive from '../live.js';
import { CATEGORY, attempt, day, todayIso } from '../money.jsx';
import { useYears } from '../terms.jsx';

export const STATUS = { ENQUIRY: 'Enquiry', APPLIED: 'Applied', TEST: 'Test or interaction', OFFERED: 'Offered', WAITLISTED: 'Waitlist', ADMITTED: 'Admitted', REJECTED: 'Not selected', WITHDRAWN: 'Withdrawn' };
export const STATUS_PILL = { ADMITTED: 'ok', OFFERED: 'warn', REJECTED: 'bad', WITHDRAWN: 'plain' };
const SOURCES = ['Walk-in', 'Website', 'Phone call', 'Parent referral', 'Advertisement', 'Other'];
const blank = { childName: '', className: '', dateOfBirth: '', gender: '', guardianName: '', motherName: '', phone: '', email: '', address: '', category: 'GENERAL', siblingAdmissionNo: '', previousSchool: '', source: 'Walk-in', notes: '', followUpOn: '' };

export function ChildFields({ form, setForm, locked }) {
  const set = (k) => (e) => setForm({ ...form, [k]: e.target.value });
  const text = (k, label, props = {}) => <label>{label}<input value={form[k] || ''} onChange={set(k)} {...props} /></label>;
  return (
    <div className="fields">
      {text('childName', 'Child’s full name', { required: true })}
      {text('className', 'Class applied for', { required: true, placeholder: '1', disabled: locked })}
      {text('dateOfBirth', 'Date of birth', { type: 'date', max: todayIso() })}
      <label>Gender<select value={form.gender || ''} onChange={set('gender')}><option value="">Choose</option><option>Girl</option><option>Boy</option><option>Other</option></select></label>
      {text('phone', 'Parent mobile', { required: true, inputMode: 'tel' })}
      {text('guardianName', 'Father or guardian')}
      {text('motherName', 'Mother')}
      {text('email', 'Email', { type: 'email' })}
      <label>Category<select value={form.category} onChange={set('category')} disabled={locked}>{Object.entries(CATEGORY).map(([k, v]) => <option key={k} value={k}>{v}</option>)}</select></label>
      {form.category === 'SIBLING' && text('siblingAdmissionNo', 'Brother or sister’s admission no.')}
      {text('address', 'Address')}
      {text('previousSchool', 'Previous school')}
      <label>Heard from<select value={form.source || ''} onChange={set('source')}>{SOURCES.map((s) => <option key={s}>{s}</option>)}</select></label>
      {text('followUpOn', 'Call back on', { type: 'date' })}
      {text('notes', 'Notes')}
    </div>
  );
}

export default function Admissions() {
  const go = useNavigate();
  const { data: y, years, chosen, setYear } = useYears();
  // From the second semester, new admissions are usually for next year.
  const year = chosen || (y?.years?.length ? (y.currentSemester === 2 ? years[years.indexOf(y.current) - 1] || y.current : y.current) : '');
  const [data, setData] = useState(null);
  const [stage, setStage] = useState('');
  const [q, setQ] = useState('');
  const [form, setForm] = useState(null);
  const [error, setError] = useState('');
  const [msg, setMsg] = useState('');
  const [busy, setBusy] = useState(false);

  const load = useCallback(() => { if (year) api.get('/admissions', { params: { year } }).then((r) => setData(r.data)).catch((e) => setError(errorText(e))); }, [year]);
  useEffect(load, [load]);
  useLive((c) => { if (c.type === 'admissions' || c.type === 'fees') load(); });

  const save = (e) => {
    e.preventDefault();
    attempt({ setBusy, setError, setMsg }, async () => { const r = await api.post('/admissions', { ...form, year }); go(`/admissions/${r.data.id}`); }, errorText);
  };

  const all = data?.applications || [];
  const count = (s) => all.filter((a) => a.status === s).length;
  const shown = all.filter((a) => (!stage || a.status === stage) && `${a.childName} ${a.number} ${a.phone} ${a.className}`.toLowerCase().includes(q.toLowerCase()));
  const today = todayIso();

  return (
    <div className="page">
      <div className="page-head">
        <div><h1>Admissions</h1><p className="muted">From the first enquiry to a confirmed seat.</p></div>
        <div className="row"><label className="inline">For year<select value={year} onChange={(e) => setYear(e.target.value)}>{years.map((v) => <option key={v}>{v}</option>)}</select></label>
          {!form && <button className="btn" onClick={() => setForm(blank)}>New enquiry</button>}</div>
      </div>
      {error && <p className="error" role="alert">{error}</p>}{msg && <p className="ok-text">{msg}</p>}

      {form && (
        <form className="card" onSubmit={save}>
          <h2>New enquiry for {year}</h2>
          <ChildFields form={form} setForm={setForm} />
          <p className="muted">Name, class and mobile are enough for an enquiry. The rest can be added later.</p>
          <div className="row"><button className="btn" disabled={busy}>Save enquiry</button><button type="button" className="link" onClick={() => setForm(null)}>Cancel</button></div>
        </form>
      )}

      <div className="stages" role="group" aria-label="Stage">
        <button aria-pressed={!stage} onClick={() => setStage('')}><strong>{all.length}</strong>All</button>
        {Object.entries(STATUS).map(([k, v]) => <button key={k} aria-pressed={stage === k} onClick={() => setStage(k)}><strong>{count(k)}</strong>{v}</button>)}
      </div>

      <section className="card">
        <div className="row between"><h2>Applications</h2><input className="search" placeholder="Search name, number or mobile" value={q} onChange={(e) => setQ(e.target.value)} /></div>
        <table>
          <thead><tr><th>No.</th><th>Child</th><th>Class</th><th>Mobile</th><th>Category</th><th>Stage</th><th>Call back</th></tr></thead>
          <tbody>
            {shown.map((a) => (
              <tr key={a.id}><td className="nowrap">{a.number}</td><td><Link to={`/admissions/${a.id}`}>{a.childName}</Link></td><td>{a.className}</td><td>{a.phone}</td><td>{CATEGORY[a.category]}</td>
                <td><span className={`pill flush ${STATUS_PILL[a.status] || 'info'}`}>{STATUS[a.status]}</span>{a.status === 'OFFERED' && a.offerValidTill < today && <span className="pill bad">Offer ended</span>}</td>
                <td className="nowrap">{a.followUpOn && !['ADMITTED', 'REJECTED', 'WITHDRAWN'].includes(a.status) ? <>{day(a.followUpOn)}{a.followUpOn <= today && <span className="pill warn">Call now</span>}</> : '—'}</td></tr>
            ))}
            {data && !shown.length && <tr><td colSpan="7" className="muted">No applications here.</td></tr>}
          </tbody>
        </table>
      </section>

      <section className="card">
        <h2>Seats for {year}</h2>
        <table>
          <thead><tr><th>Class</th><th className="num">Seats</th><th className="num">Students</th><th className="num">Offered</th><th className="num">Free</th><th className="num">Being considered</th><th className="num">Waitlist</th><th className="num">RTE admitted</th></tr></thead>
          <tbody>
            {data?.seats.map((s) => <tr key={s.className}><td>{s.className}</td><td className="num">{s.seats || 'Not set'}</td><td className="num">{s.students}</td><td className="num">{s.offered}</td><td className={`num${s.free === 0 ? ' low' : ''}`}>{s.free ?? '—'}</td><td className="num">{s.applied}</td><td className="num">{s.waiting}</td><td className="num">{s.rte}</td></tr>)}
            {data && !data.seats.length && <tr><td colSpan="8" className="muted">Set seats and fees for each class in <Link to={`/fees?tab=setup&year=${year}`}>Fee setup</Link>.</td></tr>}
          </tbody>
        </table>
        <p className="muted">Students counts those registered for {year}. An offer holds a seat until its last date.</p>
      </section>
    </div>
  );
}

import { useCallback, useEffect, useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import api, { errorText } from '../api.js';
import useLive from '../live.js';
import { BillTable, CATEGORY, PaymentFields, attempt, day, newPayment, paymentBody, paymentReady, rupees, todayIso } from '../money.jsx';
import { ChildFields, STATUS, STATUS_PILL } from './Admissions.jsx';

const CLOSED = ['ADMITTED', 'REJECTED', 'WITHDRAWN'];

export default function Application() {
  const { id } = useParams();
  const [d, setD] = useState(null);
  const [form, setForm] = useState(null);
  const [error, setError] = useState('');
  const [msg, setMsg] = useState('');
  const [busy, setBusy] = useState(false);
  const ui = { setBusy, setError, setMsg };

  const load = useCallback(() => api.get(`/admissions/${id}`).then((r) => setD(r.data)).catch((e) => setError(errorText(e))), [id]);
  useEffect(() => { load(); }, [load]);
  useLive((c) => { if (c.type === 'admissions' || c.type === 'fees') load(); });

  if (!d) return <div className="page"><h1>Application</h1>{error ? <p className="error">{error}</p> : <p className="muted">Loading…</p>}</div>;
  const a = d.application;
  const closed = CLOSED.includes(a.status);
  const act = (work, text) => attempt(ui, async () => { await work(); await load(); return text; }, errorText);
  const move = (body, text) => act(() => api.post(`/admissions/${id}/move`, body), text);
  const pending = Object.values(a.documents).filter((s) => s === 'PENDING').length;

  return (
    <div className="page">
      <Link to={`/admissions?year=${a.year}`}>Back to admissions</Link>
      <div className="page-head">
        <div><h1>{a.childName} <span className={`pill ${STATUS_PILL[a.status] || 'info'}`}>{STATUS[a.status]}</span></h1>
          <p className="muted">{a.number}, class {a.className}, {a.year}, {CATEGORY[a.category]}. Mobile {a.phone}</p></div>
        {a.studentId && <Link className="btn" to={`/fees/student/${a.studentId}`}>Fee account</Link>}
      </div>
      {msg && <p className="ok-text" role="status">{msg}</p>}{error && <p className="error" role="alert">{error}</p>}

      {!closed && <NextStep key={a.status + (a.testOn || '') + (a.testScore ?? '') + d.offerOpen} d={d} act={act} move={move} busy={busy} ui={ui} />}
      {(a.status === 'REJECTED' || a.status === 'WITHDRAWN') && <section className="card"><p>This application is closed.</p><div className="row"><button className="btn ghost" disabled={busy} onClick={() => move({ status: 'APPLIED' }, 'Opened again.')}>Open again</button></div></section>}

      <div className="grid2">
        <section className="card">
          <h2>Documents {pending > 0 && <span className="pill warn">{pending} pending</span>}</h2>
          <table><tbody>
            {Object.entries(a.documents).map(([name, state]) => (
              <tr key={name}><td>{name}</td><td className="num"><select aria-label={name} value={state} onChange={(e) => act(() => api.post(`/admissions/${id}/document`, { name, state: e.target.value }), '')}>
                <option value="PENDING">Pending</option><option value="RECEIVED">Received</option><option value="VERIFIED">Verified</option></select></td></tr>
            ))}
          </tbody></table>
          <p className="muted">Pending documents do not stop an admission. The Right to Education Act does not allow refusing a child for a missing certificate. Aadhaar numbers are not stored here.</p>
        </section>
        <section className="card">
          <h2>History</h2>
          <ul className="history">{[...a.events].reverse().map((e, i) => <li key={i}>{day(e.at)}, {e.at.slice(11)}: {e.text}</li>)}</ul>
          {d.payments.map((p) => <p key={p.id}><Link to={`/receipts/${p.id}`}>Receipt {p.receiptNo}</Link></p>)}
          {a.testScore != null && <p>Test: {a.testScore} of {a.testMax}{a.testRemark ? `. ${a.testRemark}` : ''}</p>}
        </section>
      </div>

      {a.status !== 'ADMITTED' && (form ? (
        <form className="card" onSubmit={async (e) => { e.preventDefault(); if (await act(() => api.put(`/admissions/${id}`, form), 'Details saved.')) setForm(null); }}>
          <h2>Child and family</h2><ChildFields form={form} setForm={setForm} locked={a.status === 'OFFERED'} />
          <div className="row"><button className="btn" disabled={busy}>Save details</button><button type="button" className="link" onClick={() => setForm(null)}>Cancel</button></div>
        </form>
      ) : (
        <section className="card">
          <div className="row between"><h2>Child and family</h2><button className="btn ghost sm" onClick={() => setForm(a)}>Edit</button></div>
          <dl className="facts">
            <div><dt>Date of birth</dt><dd>{day(a.dateOfBirth)}{d.age != null && ` (${d.age} years on ${day(d.ageAsOn)})`}</dd></div>
            <div><dt>Gender</dt><dd>{a.gender || '—'}</dd></div><div><dt>Father or guardian</dt><dd>{a.guardianName || '—'}</dd></div><div><dt>Mother</dt><dd>{a.motherName || '—'}</dd></div>
            <div><dt>Email</dt><dd>{a.email || '—'}</dd></div><div><dt>Address</dt><dd>{a.address || '—'}</dd></div><div><dt>Previous school</dt><dd>{a.previousSchool || '—'}</dd></div>
            <div><dt>Heard from</dt><dd>{a.source || '—'}</dd></div><div><dt>Call back on</dt><dd>{day(a.followUpOn)}</dd></div><div><dt>Notes</dt><dd>{a.notes || '—'}</dd></div>
          </dl>
        </section>
      ))}
    </div>
  );
}

function NextStep({ d, act, move, busy, ui }) {
  const a = d.application;
  const rte = a.category === 'RTE';
  const [pay, setPay] = useState(() => newPayment(d.applicationFee));
  const [testOn, setTestOn] = useState(a.testOn || '');
  const [score, setScore] = useState({ score: a.testScore ?? '', max: a.testMax ?? 100, remark: a.testRemark || '' });
  const [closing, setClosing] = useState('');
  const [reason, setReason] = useState('');
  const tooYoung = d.minAge > 0 && d.age != null && d.age < d.minAge;
  const full = d.seats > 0 && d.taken >= d.seats;

  return (
    <section className="card callout">
      <h2>Next step</h2>
      {a.status === 'ENQUIRY' && <>
        <p>{d.applicationFee > 0 ? `Collect the application fee of ${rupees(d.applicationFee)} to submit the application.` : rte ? 'RTE applications are free.' : 'Submit the application.'}</p>
        {d.applicationFee > 0 && <PaymentFields value={pay} onChange={setPay} fixedAmount={d.applicationFee} />}
        <div className="row"><button className="btn" disabled={busy || (d.applicationFee > 0 && !paymentReady(pay))} onClick={() => act(() => api.post(`/admissions/${a.id}/apply`, d.applicationFee > 0 ? paymentBody(pay) : {}), 'Application submitted.')}>{d.applicationFee > 0 ? 'Collect fee and submit' : 'Submit application'}</button></div>
      </>}

      {['APPLIED', 'TEST', 'WAITLISTED'].includes(a.status) && <>
        {rte ? <p>RTE applicants are not tested or interviewed. Offer the allotted seat.</p> : (
          <div className="row">
            <label className="inline">Test or interaction date<input type="date" value={testOn} onChange={(e) => setTestOn(e.target.value)} /></label>
            <button className="btn ghost" disabled={busy || !testOn || testOn === a.testOn} onClick={() => move({ status: 'TEST', date: testOn }, 'Date saved.')}>{a.testOn ? 'Change date' : 'Set date'}</button>
          </div>
        )}
        {a.status === 'TEST' && <div className="row">
          <label className="inline">Score<input type="number" min="0" style={{ width: 90 }} value={score.score} onChange={(e) => setScore({ ...score, score: e.target.value })} /></label>
          <label className="inline">out of<input type="number" min="1" style={{ width: 90 }} value={score.max} onChange={(e) => setScore({ ...score, max: e.target.value })} /></label>
          <label className="inline">Remark<input value={score.remark} onChange={(e) => setScore({ ...score, remark: e.target.value })} /></label>
          <button className="btn ghost" disabled={busy || score.score === ''} onClick={() => move({ status: 'TEST', score: Number(score.score), max: Number(score.max), remark: score.remark }, 'Result saved.')}>Save result</button>
        </div>}
        {tooYoung && <p className="error">The child will be {d.age} on {day(d.ageAsOn)}. Class {a.className} needs {d.minAge} completed years.</p>}
        {!d.feesReady && !rte && <p className="error">Class {a.className} has no fees for {a.year}. <Link to={`/fees?tab=setup&year=${a.year}`}>Set them up</Link> before making an offer.</p>}
        <p className="muted">{d.seats > 0 ? `${Math.max(0, d.seats - d.taken)} of ${d.seats} seats free in class ${a.className}.` : `No seat limit is set for class ${a.className}.`}</p>
        <div className="row">
          <button className="btn" disabled={busy || tooYoung || full || (!d.feesReady && !rte)} onClick={() => move({ status: 'OFFERED' }, 'Seat offered.')}>Offer seat</button>
          {a.status !== 'WAITLISTED' && <button className="btn ghost" disabled={busy} onClick={() => move({ status: 'WAITLISTED' }, 'Added to the waitlist.')}>Waitlist</button>}
        </div>
      </>}

      {a.status === 'OFFERED' && (d.offerOpen ? <Admit d={d} ui={ui} busy={busy} /> : <>
        <p>The offer ended on {day(a.offerValidTill)}, so the seat is free again.</p>
        <div className="row"><button className="btn" disabled={busy || full} onClick={() => move({ status: 'OFFERED' }, 'Seat offered again.')}>Offer again</button><button className="btn ghost" disabled={busy} onClick={() => move({ status: 'WAITLISTED' }, 'Added to the waitlist.')}>Waitlist</button></div>
      </>)}

      <div className="row">
        {!closing && a.status !== 'ENQUIRY' && <button className="link danger" onClick={() => setClosing('REJECTED')}>Not selected</button>}
        {!closing && <button className="link danger" onClick={() => setClosing('WITHDRAWN')}>Family withdrew</button>}
        {closing && <><label className="inline">Reason<input autoFocus value={reason} onChange={(e) => setReason(e.target.value)} /></label>
          <button className="btn" disabled={busy || !reason.trim()} onClick={() => move({ status: closing, reason }, 'Application closed.')}>{closing === 'REJECTED' ? 'Close as not selected' : 'Close as withdrawn'}</button><button className="link" onClick={() => setClosing('')}>Cancel</button></>}
      </div>
    </section>
  );
}

function Admit({ d, ui, busy }) {
  const a = d.application;
  const go = useNavigate();
  const rte = a.category === 'RTE';
  const [f, setF] = useState(() => {
    // A child who joins during the year starts from the instalment that is due next.
    const next = d.instalments.findIndex((i) => i.dueDate >= todayIso());
    return { section: 'A', semester: 1, payInFull: false, fromInstalment: next < 0 ? Math.max(1, d.instalments.length) : next + 1, transport: '', extraPercent: 0, concessionReason: '', approvedBy: '' };
  });
  const [pay, setPay] = useState(() => newPayment());
  const [quote, setQuote] = useState(null);
  const [bad, setBad] = useState('');
  const set = (k, v) => setF({ ...f, [k]: v });
  const body = { ...f, semester: Number(f.semester), fromInstalment: Number(f.fromInstalment), extraPercent: Number(f.extraPercent || 0) };
  const key = JSON.stringify(body);

  useEffect(() => { api.get('/academics/years').then((r) => { if (r.data.current === a.year) setF((x) => ({ ...x, semester: r.data.currentSemester })); }).catch(() => {}); }, [a.year]);
  useEffect(() => {
    let stale = false;
    api.post(`/admissions/${a.id}/quote`, JSON.parse(key)).then((r) => { if (!stale) { setQuote(r.data); setBad(''); setPay((p) => ({ ...p, amount: r.data.firstBill || '' })); } }).catch((e) => { if (!stale) { setQuote(null); setBad(errorText(e)); } });
    return () => { stale = true; };
  }, [a.id, key]);

  const admit = () => attempt(ui, async () => {
    const r = await api.post(`/admissions/${a.id}/admit`, { ...body, payment: rte || !Number(pay.amount) ? null : paymentBody(pay) });
    go(r.data.receiptId ? `/receipts/${r.data.receiptId}` : `/fees/student/${r.data.studentId}`);
  }, errorText);

  return (
    <>
      <p>Seat offered till {day(a.offerValidTill)}. {rte ? 'Choose the section and admit. RTE students pay no fees.' : 'Choose how the family will pay, collect the first payment and admit.'}</p>
      <div className="fields">
        <label>Section<input value={f.section} onChange={(e) => set('section', e.target.value)} /></label>
        <label>Joins in<select value={f.semester} onChange={(e) => set('semester', e.target.value)}><option value="1">Semester 1</option><option value="2">Semester 2</option></select></label>
        {!rte && <>
          <label>Payment plan<select value={f.payInFull ? 'full' : 'parts'} onChange={(e) => set('payInFull', e.target.value === 'full')}><option value="parts">Instalments</option><option value="full">Full year at once</option></select></label>
          <label>Charge from<select value={f.fromInstalment} onChange={(e) => set('fromInstalment', e.target.value)}>{d.instalments.map((i, n) => <option key={i.name} value={n + 1}>{i.name}</option>)}</select></label>
          <label>Transport<select value={f.transport} onChange={(e) => set('transport', e.target.value)}><option value="">No transport</option>{d.transport.map((t) => <option key={t.name} value={t.name}>{t.name} ({rupees(t.amount)} a year)</option>)}</select></label>
          <label>Extra concession on tuition (%)<input type="number" min="0" max="100" value={f.extraPercent} onChange={(e) => set('extraPercent', e.target.value)} /></label>
          {Number(f.extraPercent) > 0 && <><label>Reason<input value={f.concessionReason} onChange={(e) => set('concessionReason', e.target.value)} /></label><label>Approved by<input value={f.approvedBy} onChange={(e) => set('approvedBy', e.target.value)} /></label></>}
        </>}
      </div>
      {bad && <p className="error">{bad}</p>}
      {quote && !rte && <>
        <BillTable bills={quote.bills} />
        <p><strong>Year total {rupees(quote.total)}</strong>{quote.concession > 0 && `, after ${quote.concessionPercent}% discount of ${rupees(quote.concession)}`}. At least {rupees(quote.minimum)} is needed now to confirm the seat.</p>
        <PaymentFields value={pay} onChange={setPay} />
      </>}
      <div className="row"><button className="btn" onClick={admit} disabled={busy || !quote || (!rte && quote.minimum > 0 && (!paymentReady(pay) || Number(pay.amount) < quote.minimum))}>{rte ? 'Admit student' : 'Collect and admit'}</button></div>
    </>
  );
}

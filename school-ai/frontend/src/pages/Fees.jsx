import { useCallback, useEffect, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import api, { errorText } from '../api.js';
import useLive from '../live.js';
import { MODES, attempt, day, rupees, todayIso } from '../money.jsx';
import { useYears } from '../terms.jsx';
import FeeSetup from './fees/FeeSetup.jsx';

const TABS = [['collect', 'Collect fees'], ['online', 'Online payments'], ['dues', 'Overdue'], ['daybook', 'Day book'], ['cheques', 'Cheques'], ['classes', 'Class billing'], ['setup', 'Fee setup']];

export default function Fees() {
  const [params, setParams] = useSearchParams();
  const tab = params.get('tab') || 'collect';
  const y = useYears();
  const year = y.chosen || y.data?.current || '';
  const open = (id) => { const p = new URLSearchParams(params); p.set('tab', id); setParams(p); };
  return (
    <div className="page">
      <h1>Fees</h1>
      <div className="card">
        <div className="tabs top" role="tablist">{TABS.map(([id, label]) => <button key={id} role="tab" aria-selected={tab === id} onClick={() => open(id)}>{label}</button>)}</div>
        {(tab === 'classes' || tab === 'setup') && <div className="row pad"><label className="inline">Academic year<select value={year} onChange={(e) => y.setYear(e.target.value)}>{y.years.map((v) => <option key={v}>{v}</option>)}</select></label></div>}
      </div>
      {tab === 'collect' && <Collect />}
      {tab === 'online' && <Online />}
      {tab === 'dues' && <Dues />}
      {tab === 'daybook' && <DayBook />}
      {tab === 'cheques' && <Cheques />}
      {tab === 'classes' && year && <Classes key={year} year={year} />}
      {tab === 'setup' && year && <FeeSetup key={year} year={year} years={y.years} />}
    </div>
  );
}

/** Loads a report and reloads it when money or admissions change. */
function useReport(url, params) {
  const [data, setData] = useState(null);
  const [error, setError] = useState('');
  const key = JSON.stringify(params || {});
  const load = useCallback(() => { api.get(url, { params: JSON.parse(key) }).then((r) => { setData(r.data); setError(''); }).catch((e) => setError(errorText(e))); }, [url, key]);
  useEffect(load, [load]);
  useLive((c) => { if (['fees', 'admissions', 'registration'].includes(c.type)) load(); });
  return { data, error, load };
}

function Collect() {
  const { data: students, error } = useReport('/students');
  const { data: dues } = useReport('/finance/dues');
  const [q, setQ] = useState('');
  const due = Object.fromEntries((dues?.rows || []).map((r) => [r.studentId, r.total]));
  const text = q.trim().toLowerCase();
  const found = text ? (students || []).filter((s) => `${s.name} ${s.admissionNo} ${s.guardianPhone} ${s.guardianName} ${s.className}${s.section}`.toLowerCase().includes(text)).slice(0, 25) : [];
  return (
    <section className="card">
      <h2>Find a student</h2>
      <input className="search big" autoFocus placeholder="Name, admission no., mobile or class" value={q} onChange={(e) => setQ(e.target.value)} />
      {error && <p className="error">{error}</p>}
      {text ? (
        <table><thead><tr><th>Adm. no.</th><th>Name</th><th>Class</th><th>Parent</th><th>Mobile</th><th className="num">Overdue</th></tr></thead>
          <tbody>{found.map((s) => <tr key={s.id}><td>{s.admissionNo}</td><td><Link to={`/fees/student/${s.id}`}>{s.name}</Link>{s.status === 'LEFT' && <span className="pill plain">Left</span>}</td><td>{s.className} {s.section}</td><td>{s.guardianName}</td><td>{s.guardianPhone}</td><td className="num">{due[s.id] ? rupees(due[s.id]) : '—'}</td></tr>)}
            {!found.length && <tr><td colSpan="6" className="muted">No student matches.</td></tr>}</tbody></table>
      ) : <p className="muted">Open a student to see bills, collect a payment and print the receipt.</p>}
    </section>
  );
}

const CLAIM = { PENDING: ['warn', 'Waiting'], APPROVED: ['ok', 'Approved'], REJECTED: ['bad', 'Rejected'] };

function Online() {
  const { data, error, load } = useReport('/finance/claims');
  const { data: school } = useReport('/academics/settings');
  const [err, setError] = useState('');
  const [msg, setMsg] = useState('');
  const [busy, setBusy] = useState(false);
  const act = (work, text) => attempt({ setBusy, setError, setMsg }, async () => { await work(); load(); return text; }, errorText);
  const approve = (c) => { if (window.confirm(`Is ${rupees(c.amount)} with UPI reference ${c.reference} in the school bank account? Approving makes the receipt.`)) act(() => api.post(`/finance/claims/${c.id}/approve`), `Receipt made for ${c.studentName}.`); };
  const reject = (c) => { const reason = window.prompt('Reason. The student will see it.'); if (reason) act(() => api.post(`/finance/claims/${c.id}/reject`, { reason }), 'Payment rejected.'); };
  return (
    <section className="card">
      <h2>UPI payments reported by students</h2>
      {school && !school.upiId && <p className="note">Add the school UPI ID in <Link to="/school">School details</Link> so students can pay online.</p>}
      <p className="muted">Find each reference number, amount and date in the bank statement before you approve. The app cannot check the bank for you.</p>
      {msg && <p className="ok-text" role="status">{msg}</p>}{(err || error) && <p className="error" role="alert">{err || error}</p>}
      <table><thead><tr><th>Paid on</th><th>Name</th><th>Class</th><th>UPI reference</th><th className="num">Amount</th><th>Status</th><th /></tr></thead>
        <tbody>{data?.map((c) => <tr key={c.id}><td className="nowrap">{day(c.paidOn)}</td><td><Link to={`/fees/student/${c.studentId}`}>{c.studentName}</Link></td><td>{c.className}</td><td>{c.reference}</td><td className="num">{rupees(c.amount)}</td><td><span className={`pill flush ${CLAIM[c.status][0]}`}>{CLAIM[c.status][1]}</span>{c.reason && <div className="muted">{c.reason}</div>}</td>
          <td className="num nowrap">{c.status === 'PENDING' && <><button className="btn sm" disabled={busy} onClick={() => approve(c)}>Approve</button> <button className="link danger" disabled={busy} onClick={() => reject(c)}>Reject</button></>}{c.receiptId && <Link to={`/receipts/${c.receiptId}`}>Receipt</Link>}</td></tr>)}
          {data && !data.length && <tr><td colSpan="7" className="muted">No online payments yet.</td></tr>}</tbody></table>
    </section>
  );
}

function reminder(r, school) {
  const phone = String(r.phone || '').replace(/\D/g, '').slice(-10);
  if (!/^[6-9]\d{9}$/.test(phone)) return null;
  const text = `Dear parent, the school fee of ${rupees(r.total)} for ${r.name} (class ${r.className}) is past its due date.${r.lateFee ? ` This includes a late fee of ${rupees(r.lateFee)}.` : ''} Please pay at the school office. Kindly ignore this message if you have already paid. ${school}`;
  return `https://wa.me/91${phone}?text=${encodeURIComponent(text)}`;
}

function Dues() {
  const { data, error } = useReport('/finance/dues');
  const { data: school } = useReport('/academics/settings');
  const [cls, setCls] = useState('');
  if (!data) return <section className="card">{error ? <p className="error">{error}</p> : <p className="muted">Loading…</p>}</section>;
  const classes = [...new Set(data.rows.map((r) => r.className))].sort((a, b) => a.localeCompare(b, 'en', { numeric: true }));
  const rows = data.rows.filter((r) => !cls || r.className === cls);
  return (
    <>
      <div className="kpis">
        <div className="kpi alert"><small>Total overdue</small><strong>{rupees(data.total)}</strong><span>{data.rows.length} students, late fee included</span></div>
        <div className="kpi"><small>Up to 30 days late</small><strong>{rupees(data.upTo30)}</strong></div>
        <div className="kpi"><small>31 to 60 days</small><strong>{rupees(data.upTo60)}</strong></div>
        <div className="kpi"><small>Over 60 days</small><strong>{rupees(data.over60)}</strong></div>
      </div>
      <section className="card">
        <div className="row between"><h2>Overdue students</h2><label className="inline">Class<select value={cls} onChange={(e) => setCls(e.target.value)}><option value="">All</option>{classes.map((c) => <option key={c}>{c}</option>)}</select></label></div>
        <table>
          <thead><tr><th>Name</th><th>Class</th><th>Parent</th><th>Mobile</th><th className="num">Fee due</th><th className="num">Late fee</th><th className="num">Total</th><th className="num">Days late</th><th /></tr></thead>
          <tbody>{rows.map((r) => { const link = reminder(r, school?.schoolName || ''); return (
            <tr key={r.studentId}><td><Link to={`/fees/student/${r.studentId}`}>{r.name}</Link>{r.left && <span className="pill plain">Left</span>}</td><td>{r.className}</td><td>{r.guardianName}</td><td>{r.phone}</td><td className="num">{rupees(r.due)}</td><td className="num">{rupees(r.lateFee)}</td><td className="num">{rupees(r.total)}</td><td className="num">{r.days}</td>
              <td className="nowrap">{link && <a href={link} target="_blank" rel="noreferrer">WhatsApp reminder</a>}</td></tr>); })}
            {!rows.length && <tr><td colSpan="9" className="muted">Nothing is overdue.</td></tr>}</tbody>
        </table>
        <p className="muted">The reminder opens WhatsApp with the message typed in. You press send. A report card or transfer certificate should not be held back for unpaid fees.</p>
      </section>
    </>
  );
}

function PaymentRows({ list }) {
  return list.map((p) => <tr key={p.id}><td className="nowrap"><Link to={`/receipts/${p.id}`}>{p.receiptNo}</Link></td><td className="nowrap">{day(p.date)}</td><td>{p.payerName}</td><td>{p.className}</td><td>{MODES[p.mode]}{p.reference && ` ${p.reference}`}</td>
    <td>{p.kind === 'REFUND' ? <span className="pill flush warn">Refund</span> : p.kind === 'APPLICATION' ? 'Application fee' : 'Fees'}{p.status !== 'VALID' && <span className="pill bad">{p.status === 'BOUNCED' ? 'Bounced' : 'Cancelled'}</span>}</td><td className="num">{p.kind === 'REFUND' ? `−${rupees(p.amount)}` : rupees(p.amount)}</td></tr>);
}

function DayBook() {
  const [from, setFrom] = useState(todayIso());
  const [to, setTo] = useState(todayIso());
  const { data, error } = useReport('/finance/day-book', { from, to });
  const month = () => { setFrom(`${todayIso().slice(0, 8)}01`); setTo(todayIso()); };
  return (
    <>
      <div className="card"><div className="row"><label className="inline">From<input type="date" max={to} value={from} onChange={(e) => e.target.value && setFrom(e.target.value)} /></label><label className="inline">To<input type="date" min={from} value={to} onChange={(e) => e.target.value && setTo(e.target.value)} /></label>
        <button className="btn ghost sm" onClick={() => { setFrom(todayIso()); setTo(todayIso()); }}>Today</button><button className="btn ghost sm" onClick={month}>This month</button></div>{error && <p className="error">{error}</p>}</div>
      {data && <>
        <div className="kpis">
          <div className="kpi"><small>Received</small><strong>{rupees(data.received)}</strong><span>{data.pending > 0 ? `${rupees(data.pending)} waiting for the bank` : ''}</span></div>
          <div className="kpi"><small>Cancelled or bounced</small><strong>{rupees(data.reversed)}</strong></div>
          <div className="kpi"><small>Refunded</small><strong>{rupees(data.refunded)}</strong></div>
          <div className="kpi"><small>Net collection</small><strong>{rupees(data.net)}</strong></div>
        </div>
        <div className="grid2">
          <section className="card"><h2>By payment mode</h2><table><tbody>{Object.entries(data.modes).map(([k, v]) => <tr key={k}><td>{MODES[k]}</td><td className="num">{rupees(v)}</td></tr>)}{!Object.keys(data.modes).length && <tr><td className="muted">No collection.</td></tr>}</tbody></table></section>
          <section className="card"><h2>By fee</h2><table><tbody>{Object.entries(data.heads).map(([k, v]) => <tr key={k}><td>{k}</td><td className="num">{rupees(v)}</td></tr>)}{!Object.keys(data.heads).length && <tr><td className="muted">No collection.</td></tr>}</tbody></table></section>
        </div>
        <section className="card"><h2>Receipts and refunds</h2>
          <table><thead><tr><th>No.</th><th>Date</th><th>Name</th><th>Class</th><th>Mode</th><th>For</th><th className="num">Amount</th></tr></thead><tbody><PaymentRows list={data.payments} />{!data.payments.length && <tr><td colSpan="7" className="muted">Nothing in this period.</td></tr>}</tbody></table>
          {data.closed.length > 0 && <><h2>Cancelled or bounced in this period</h2><table><tbody>{data.closed.map((p) => <tr key={p.id}><td><Link to={`/receipts/${p.id}`}>{p.receiptNo}</Link></td><td>{p.payerName}</td><td>{p.closedReason}</td><td className="num">−{rupees(p.amount)}</td></tr>)}</tbody></table></>}
        </section>
      </>}
    </>
  );
}

function Cheques() {
  const { data, error, load } = useReport('/finance/cheques');
  const [err, setError] = useState('');
  const [msg, setMsg] = useState('');
  const [busy, setBusy] = useState(false);
  const act = (work, text) => attempt({ setBusy, setError, setMsg }, async () => { await work(); load(); return text; }, errorText);
  return (
    <section className="card">
      <h2>Cheques and drafts waiting for the bank</h2>
      <table><thead><tr><th>Receipt</th><th>Received</th><th>Name</th><th>Cheque no.</th><th>Bank</th><th className="num">Amount</th><th /></tr></thead>
        <tbody>{data?.map((p) => <tr key={p.id}><td><Link to={`/receipts/${p.id}`}>{p.receiptNo}</Link></td><td>{day(p.date)}</td><td>{p.payerName}</td><td>{p.reference}</td><td>{p.bank}</td><td className="num">{rupees(p.amount)}</td>
          <td className="num nowrap"><button className="link" disabled={busy} onClick={() => act(() => api.post(`/finance/payments/${p.id}/clear`), `${p.receiptNo} cleared.`)}>Cleared</button> <button className="link danger" disabled={busy} onClick={() => { const reason = window.prompt('Reason given by the bank'); if (reason) act(() => api.post(`/finance/payments/${p.id}/cancel`, { reason, bounced: true }), `${p.receiptNo} marked as bounced. The dues are open again.`); }}>Bounced</button></td></tr>)}
          {data && !data.length && <tr><td colSpan="7" className="muted">No cheques are waiting.</td></tr>}</tbody></table>
      {msg && <p className="ok-text" role="status">{msg}</p>}{(err || error) && <p className="error" role="alert">{err || error}</p>}
    </section>
  );
}

function Classes({ year }) {
  const { data, error, load } = useReport('/finance/classes', { year });
  const [err, setError] = useState('');
  const [msg, setMsg] = useState('');
  const [busy, setBusy] = useState(false);
  const bill = (c) => { if (window.confirm(`Create ${year} bills for ${c.notBilled} students of class ${c.className}?`)) attempt({ setBusy, setError, setMsg }, async () => { const r = await api.post('/finance/bill-class', { year, className: c.className }); load(); return `Billed ${r.data.billed} students of class ${c.className}.`; }, errorText); };
  const sum = (k) => (data || []).reduce((n, c) => n + c[k], 0);
  return (
    <section className="card">
      <h2>Billing and collection, {year}</h2>
      <table><thead><tr><th>Class</th><th className="num">Billed students</th><th className="num">Billed</th><th className="num">Discount given</th><th className="num">Collected</th><th className="num">Balance</th><th className="num">Overdue</th><th>Not billed yet</th></tr></thead>
        <tbody>{data?.map((c) => <tr key={c.className}><td>{c.className}</td><td className="num">{c.students}</td><td className="num">{rupees(c.billed)}</td><td className="num">{rupees(c.concession)}</td><td className="num">{rupees(c.collected)}</td><td className="num">{rupees(c.balance)}</td><td className={`num${c.overdue ? ' low' : ''}`}>{rupees(c.overdue)}</td>
          <td>{c.notBilled > 0 ? <button className="btn sm" disabled={busy} onClick={() => bill(c)}>Bill {c.notBilled} students</button> : '—'}</td></tr>)}
          {data && !data.length && <tr><td colSpan="8" className="muted">No fees are set for {year}. Start in Fee setup.</td></tr>}</tbody>
        {data?.length > 0 && <tfoot><tr><th>Total</th><th className="num">{sum('students')}</th><th className="num">{rupees(sum('billed'))}</th><th className="num">{rupees(sum('concession'))}</th><th className="num">{rupees(sum('collected'))}</th><th className="num">{rupees(sum('balance'))}</th><th className="num">{rupees(sum('overdue'))}</th><th /></tr></tfoot>}</table>
      <p className="muted">Class billing treats students as continuing: no one-time fees. Last year’s category and transport carry on. Set discounts or transport for one student on their fee page.</p>
      {msg && <p className="ok-text" role="status">{msg}</p>}{(err || error) && <p className="error" role="alert">{err || error}</p>}
    </section>
  );
}

import { useCallback, useEffect, useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import api, { errorText } from '../api.js';
import useLive from '../live.js';
import { BillTable, CATEGORY, MODES, PaymentFields, attempt, day, newPayment, paymentBody, paymentReady, rupees, todayIso } from '../money.jsx';

export default function StudentFees() {
  const { id } = useParams();
  const [d, setD] = useState(null);
  const [panel, setPanel] = useState('');
  const [error, setError] = useState('');
  const [msg, setMsg] = useState('');
  const [busy, setBusy] = useState(false);
  const ui = { setBusy, setError, setMsg };
  const load = useCallback(() => api.get(`/finance/students/${id}`).then((r) => setD(r.data)).catch((e) => setError(errorText(e))), [id]);
  useEffect(() => { load(); }, [load]);
  useLive((c) => { if (c.type === 'fees') load(); });
  if (!d) return <div className="page"><h1>Fee account</h1>{error ? <p className="error">{error}</p> : <p className="muted">Loading…</p>}</div>;

  const s = d.student;
  const act = async (work, text) => { const ok = await attempt(ui, async () => { await work(); await load(); return text; }, errorText); if (ok) setPanel(''); return ok; };
  const cancelBill = (b) => { const reason = window.prompt(`Reason for cancelling ${b.billNo || b.term}`); if (reason) act(() => api.post(`/finance/bills/${b.id}/cancel`, { reason }), 'Bill cancelled.'); };
  const live = d.bills.filter((x) => !x.bill.cancelled);
  const gone = d.bills.filter((x) => x.bill.cancelled);
  const tab = (k, label) => <button className="btn ghost sm" aria-pressed={panel === k} onClick={() => setPanel(panel === k ? '' : k)}>{label}</button>;

  return (
    <div className="page">
      <Link to="/fees">Back to fees</Link>
      <div className="page-head">
        <div><h1>{s.name}{s.status === 'LEFT' && <span className="pill plain">Left {day(s.leftOn)}</span>}</h1><p className="muted">{s.admissionNo}, class {s.className} {s.section}. {s.guardianName}, {s.guardianPhone}</p></div>
        <div className="row">{tab('plan', 'Fee plan')}{tab('charge', 'Add charge')}{d.netPaid > 0 && tab('refund', 'Refund')}{s.status !== 'LEFT' && tab('leave', 'Student is leaving')}</div>
      </div>
      {msg && <p className="ok-text" role="status">{msg}</p>}{error && <p className="error" role="alert">{error}</p>}

      <div className="kpis">
        <div className="kpi alert"><small>Overdue now</small><strong>{rupees(d.overdue)}</strong><span>{d.lateFee > 0 ? `${rupees(d.lateFee)} late fee included` : 'Past the due date'}</span></div>
        <div className="kpi"><small>Total balance</small><strong>{rupees(d.balance + d.lateFee)}</strong><span>Includes bills due later</span></div>
        <div className="kpi"><small>Paid so far</small><strong>{rupees(d.netPaid)}</strong><span>{d.depositPaid > 0 ? `${rupees(d.depositPaid)} is a refundable deposit` : 'After refunds'}</span></div>
      </div>

      {panel === 'plan' && <Plan d={d} act={act} busy={busy} />}
      {panel === 'charge' && <Charge act={act} id={id} busy={busy} />}
      {panel === 'refund' && <Refund d={d} act={act} busy={busy} />}
      {panel === 'leave' && <Leave act={act} id={id} busy={busy} deposit={d.depositPaid} />}
      {!panel && d.balance > 0 && <Collect key={d.balance} d={d} ui={ui} busy={busy} />}

      <section className="card">
        <h2>Bills</h2>
        <table><thead><tr><th>Bill</th><th>Due date</th><th>Fees</th><th className="num">Amount</th><th className="num">Paid</th><th className="num">Balance</th><th>Status</th><th /></tr></thead>
          <tbody>{live.map(({ bill: b, balance, lateFee }) => (
            <tr key={b.id}><td>{b.term}<br /><small className="muted">{b.year} {b.billNo}</small></td><td className="nowrap">{day(b.dueDate)}</td>
              <td>{b.lines.map((l) => <div key={l.head}>{l.head} {rupees(l.amount)}{l.concession > 0 && <small className="muted"> less {rupees(l.concession)}</small>}</div>)}{lateFee > 0 && <div className="low">Late fee till today {rupees(lateFee)}</div>}{b.lateFeeWaived > 0 && <small className="muted">Late fee of {rupees(b.lateFeeWaived)} waived</small>}</td>
              <td className="num">{rupees(b.amount)}</td><td className="num">{rupees(b.paid)}</td><td className="num">{rupees(balance)}</td>
              <td>{balance <= 0 ? <span className="pill flush ok">Paid</span> : b.dueDate < todayIso() ? <span className="pill flush bad">Overdue</span> : <span className="pill flush plain">Due later</span>}</td>
              <td>{b.paid === 0 && <button className="link danger" disabled={busy} onClick={() => cancelBill(b)}>Cancel</button>}</td></tr>))}
            {!live.length && <tr><td colSpan="8" className="muted">{d.accounts.some((a) => a.category === 'RTE') ? 'RTE student. No fees are charged.' : <>No bills yet. Use Fee plan above, or bill the whole class in <Link to="/fees?tab=classes">Class billing</Link>.</>}</td></tr>}</tbody></table>
        {gone.length > 0 && <details><summary>{gone.length} cancelled bills</summary><ul className="history">{gone.map(({ bill: b }) => <li key={b.id}>{b.billNo} {b.term}, {rupees(b.amount)}: {b.cancelReason}</li>)}</ul></details>}
      </section>

      <section className="card">
        <h2>Receipts and refunds</h2>
        <table><thead><tr><th>No.</th><th>Date</th><th>Paid by</th><th className="num">Amount</th><th>Status</th></tr></thead>
          <tbody>{d.payments.map((p) => <tr key={p.id}><td><Link to={`/receipts/${p.id}`}>{p.receiptNo}</Link></td><td>{day(p.date)}</td><td>{MODES[p.mode]} {p.reference}</td><td className="num">{p.kind === 'REFUND' ? '−' : ''}{rupees(p.amount)}</td>
            <td>{p.status !== 'VALID' ? <span className="pill flush bad">{p.status === 'BOUNCED' ? 'Bounced' : 'Cancelled'}</span> : p.clearancePending ? <span className="pill flush warn">Waiting for bank</span> : <span className="pill flush ok">{p.kind === 'REFUND' ? 'Refunded' : p.kind === 'APPLICATION' ? 'Application fee' : 'Received'}</span>}</td></tr>)}
            {!d.payments.length && <tr><td colSpan="5" className="muted">No payments yet.</td></tr>}</tbody></table>
      </section>
    </div>
  );
}

function Collect({ d, ui, busy }) {
  const go = useNavigate();
  const [pay, setPay] = useState(() => newPayment(d.overdue || d.bills.find((b) => b.balance > 0)?.balance || ''));
  const [waive, setWaive] = useState(false);
  const [why, setWhy] = useState('');
  const max = d.balance + (waive ? 0 : d.lateFee);
  const collect = () => attempt(ui, async () => {
    const r = await api.post('/finance/payments', { ...paymentBody(pay), studentId: d.student.id, waiveLateFee: waive, waiverReason: why });
    go(`/receipts/${r.data.id}`);
  }, errorText);
  const flip = (on) => { setWaive(on); if (Number(pay.amount) === d.overdue || Number(pay.amount) === d.overdue - d.lateFee) setPay({ ...pay, amount: on ? d.overdue - d.lateFee : d.overdue }); };
  return (
    <section className="card callout">
      <h2>Collect a payment</h2>
      <PaymentFields value={pay} onChange={setPay} />
      {d.lateFee > 0 && <div className="row"><label className="inline"><input type="checkbox" checked={waive} onChange={(e) => flip(e.target.checked)} />Waive the late fee</label>{waive && <label className="inline">Reason<input value={why} onChange={(e) => setWhy(e.target.value)} /></label>}</div>}
      <p className="muted">The oldest dues are settled first. Up to {rupees(max)} can be paid now, including bills due later.</p>
      <div className="row"><button className="btn" onClick={collect} disabled={busy || !paymentReady(pay) || Number(pay.amount) > max || (waive && !why.trim())}>Collect and print receipt</button></div>
    </section>
  );
}

function Plan({ d, act, busy }) {
  const [years, setYears] = useState([]);
  const [setup, setSetup] = useState(null);
  const [f, setF] = useState(null);
  const [preview, setPreview] = useState(null);
  const [bad, setBad] = useState('');
  const pick = useCallback((year) => {
    const old = d.accounts.find((a) => a.year === year);
    setF(old || { year, className: d.student.className, category: 'GENERAL', newAdmission: false, payInFull: false, fromInstalment: 1, transport: '', extraPercent: 0, concessionReason: '', approvedBy: '' });
    api.get('/finance/plan', { params: { year } }).then((r) => setSetup(r.data)).catch((e) => setBad(errorText(e)));
  }, [d]);
  useEffect(() => { api.get('/academics/years').then((r) => { setYears(r.data.years); pick(r.data.current); }).catch((e) => setBad(errorText(e))); }, []); // eslint-disable-line
  const body = f && { ...f, studentId: d.student.id, extraPercent: Number(f.extraPercent || 0), fromInstalment: Number(f.fromInstalment) };
  const key = JSON.stringify(body);
  useEffect(() => {
    if (!f) return undefined;
    let stale = false;
    api.post('/finance/preview', JSON.parse(key)).then((r) => { if (!stale) { setPreview(r.data); setBad(''); } }).catch((e) => { if (!stale) { setPreview(null); setBad(errorText(e)); } });
    return () => { stale = true; };
  }, [key]); // eslint-disable-line
  if (!f || !setup) return <section className="card">{bad ? <p className="error">{bad}</p> : <p className="muted">Loading…</p>}</section>;
  const set = (k, v) => setF({ ...f, [k]: v });
  return (
    <section className="card callout">
      <h2>Fee plan</h2>
      <div className="fields">
        <label>Year<select value={f.year} onChange={(e) => pick(e.target.value)}>{years.map((y) => <option key={y}>{y}</option>)}</select></label>
        <label>Class<input value={f.className} onChange={(e) => set('className', e.target.value)} /></label>
        <label>Category<select value={f.category} onChange={(e) => set('category', e.target.value)}>{Object.entries(CATEGORY).map(([k, v]) => <option key={k} value={k}>{v}</option>)}</select></label>
        <label>Payment plan<select value={f.payInFull ? 'full' : 'parts'} onChange={(e) => set('payInFull', e.target.value === 'full')}><option value="parts">Instalments</option><option value="full">Full year at once</option></select></label>
        <label>Charge from<select value={f.fromInstalment} onChange={(e) => set('fromInstalment', e.target.value)}>{setup.instalments.map((i, n) => <option key={i.name} value={n + 1}>{i.name}</option>)}</select></label>
        <label>Transport<select value={f.transport || ''} onChange={(e) => set('transport', e.target.value)}><option value="">No transport</option>{setup.transport.map((t) => <option key={t.name} value={t.name}>{t.name} ({rupees(t.amount)} a year)</option>)}</select></label>
        <label>Extra concession on tuition (%)<input type="number" min="0" max="100" value={f.extraPercent} onChange={(e) => set('extraPercent', e.target.value)} /></label>
        {Number(f.extraPercent) > 0 && <><label>Reason<input value={f.concessionReason || ''} onChange={(e) => set('concessionReason', e.target.value)} /></label><label>Approved by<input value={f.approvedBy || ''} onChange={(e) => set('approvedBy', e.target.value)} /></label></>}
      </div>
      <label className="inline"><input type="checkbox" checked={f.newAdmission} onChange={(e) => set('newAdmission', e.target.checked)} />New admission this year (adds one-time fees)</label>
      {bad && <p className="error">{bad}</p>}
      {preview && preview.bills.length > 0 && <><BillTable bills={preview.bills} /><p><strong>Year total {rupees(preview.total)}</strong>{preview.concession > 0 && `, after ${rupees(preview.concession)} discount`}</p></>}
      {preview && !preview.bills.length && <p>No fees are charged for this category.</p>}
      <p className="muted">Saving replaces this year’s bills that have no payment. Bills with a payment stay as they are.</p>
      <div className="row"><button className="btn" disabled={busy || !preview} onClick={() => act(() => api.post('/finance/accounts', body), 'Fee plan saved.')}>Save and create bills</button></div>
    </section>
  );
}

function Charge({ act, id, busy }) {
  const [f, setF] = useState({ name: '', amount: '', date: todayIso() });
  return (
    <section className="card callout"><h2>Add a charge</h2>
      <div className="fields"><label>For<input value={f.name} placeholder="School trip" onChange={(e) => setF({ ...f, name: e.target.value })} /></label><label>Amount (₹)<input type="number" min="1" step="1" value={f.amount} onChange={(e) => setF({ ...f, amount: e.target.value })} /></label><label>Due date<input type="date" value={f.date} onChange={(e) => setF({ ...f, date: e.target.value })} /></label></div>
      <div className="row"><button className="btn" disabled={busy || !f.name.trim() || !(Number(f.amount) > 0)} onClick={() => act(() => api.post(`/finance/students/${id}/charge`, { ...f, amount: Number(f.amount) }), 'Charge added.')}>Add charge</button></div></section>
  );
}

function Refund({ d, act, busy }) {
  const refunded = d.payments.some((p) => p.kind === 'REFUND' && p.status === 'VALID');
  const [pay, setPay] = useState(() => ({ ...newPayment(refunded ? '' : d.depositPaid || ''), mode: 'BANK' }));
  return (
    <section className="card callout"><h2>Refund</h2>
      <PaymentFields value={pay} onChange={setPay} dateLabel="Paid on" />
      <label>Reason<input value={pay.note} placeholder="Caution deposit returned" onChange={(e) => setPay({ ...pay, note: e.target.value })} /></label>
      <p className="muted">Up to {rupees(d.netPaid)} can be refunded. This records a refund you have paid. It does not send money.</p>
      <div className="row"><button className="btn" disabled={busy || !paymentReady(pay) || !pay.note.trim() || Number(pay.amount) > d.netPaid} onClick={() => act(() => api.post('/finance/refunds', { ...paymentBody(pay), studentId: d.student.id }), 'Refund recorded.')}>Record refund</button></div></section>
  );
}

function Leave({ act, id, busy, deposit }) {
  const [f, setF] = useState({ date: todayIso(), reason: '' });
  return (
    <section className="card callout"><h2>Student is leaving</h2>
      <div className="fields"><label>Last day<input type="date" value={f.date} onChange={(e) => setF({ ...f, date: e.target.value })} /></label><label>Reason<input value={f.reason} onChange={(e) => setF({ ...f, reason: e.target.value })} /></label></div>
      <p className="muted">Unpaid instalments due after the last day are cancelled. Older dues stay.{deposit > 0 && ` Then use Refund to return the deposit of ${rupees(deposit)}.`}</p>
      <div className="row"><button className="btn" disabled={busy || !f.reason.trim()} onClick={() => act(() => api.post(`/finance/students/${id}/leave`, f), 'Marked as left.')}>Mark as left</button></div></section>
  );
}

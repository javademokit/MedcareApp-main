import { useCallback, useEffect, useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import qrcode from 'qrcode-generator';
import api, { errorText } from '../../api.js';
import { MODES, attempt, day, rupees, todayIso } from '../../money.jsx';

const CLAIM = { PENDING: ['warn', 'School is checking'], APPROVED: ['ok', 'Approved'], REJECTED: ['bad', 'Not accepted'] };

export default function PortalFees() {
  const [d, setD] = useState(null);
  const [error, setError] = useState('');
  const [msg, setMsg] = useState('');
  const load = useCallback(() => api.get('/portal/fees').then((r) => { setD(r.data); setError(''); }).catch((e) => setError(errorText(e))), []);
  // Coming back from the UPI app, or after the school approves, shows the latest balance.
  useEffect(() => { load(); window.addEventListener('focus', load); return () => window.removeEventListener('focus', load); }, [load]);
  if (!d) return <div className="page"><h1>Fees</h1>{error ? <p className="error" role="alert">{error}</p> : <p className="muted">Loading…</p>}</div>;

  const waiting = d.claims.filter((c) => c.status === 'PENDING').reduce((n, c) => n + c.amount, 0);
  const left = d.balance + d.lateFee - waiting;
  return (
    <div className="page">
      <h1>Fees</h1>
      <div className="kpis">
        <div className={`kpi${d.overdue ? ' alert' : ''}`}><small>Overdue now</small><strong>{rupees(d.overdue)}</strong><span>{d.lateFee > 0 ? `${rupees(d.lateFee)} late fee included` : 'Past the due date'}</span></div>
        <div className="kpi"><small>Total balance</small><strong>{rupees(d.balance + d.lateFee)}</strong><span>{waiting > 0 ? `${rupees(waiting)} is being checked by the school` : 'Includes bills due later'}</span></div>
        <div className="kpi"><small>Paid so far</small><strong>{rupees(d.netPaid)}</strong></div>
      </div>
      {error && <p className="error" role="alert">{error}</p>}
      {msg && <p className="ok-text" role="status">{msg}</p>}
      {left > 0 && (d.upiId ? <Pay key={left} d={d} left={left} waiting={waiting} done={async () => { await load(); setMsg('Payment sent to the school. Your receipt appears here after they check it.'); }} />
        : <p className="note">Online payment is not set up yet. Please pay at the school office.</p>)}

      {d.claims.length > 0 && <section className="card"><h2>Payments you reported</h2>
        <table><thead><tr><th>Paid on</th><th>UPI reference</th><th className="num">Amount</th><th>Status</th></tr></thead>
          <tbody>{d.claims.map((c) => <tr key={c.id}><td>{day(c.paidOn)}</td><td>{c.reference}</td><td className="num">{rupees(c.amount)}</td><td><span className={`pill flush ${CLAIM[c.status][0]}`}>{CLAIM[c.status][1]}</span>{c.reason && <div>{c.reason}</div>}{c.receiptId && <div><Link to={`/portal/receipts/${c.receiptId}`}>Receipt</Link></div>}</td></tr>)}</tbody></table></section>}

      <section className="card"><h2>Bills</h2>
        <table><thead><tr><th>Bill</th><th>Fees</th><th className="num">Amount</th><th className="num">Balance</th><th>Status</th></tr></thead>
          <tbody>{d.bills.map((b) => <tr key={b.id}><td>{b.term}<br /><small className="muted">Due {day(b.dueDate)}</small></td><td>{b.lines.map((l) => <div key={l.head}>{l.head} {rupees(l.amount)}</div>)}{b.lateFee > 0 && <div className="low">Late fee till today {rupees(b.lateFee)}</div>}</td><td className="num">{rupees(b.amount)}</td><td className="num">{rupees(b.balance + b.lateFee)}</td>
            <td>{b.balance <= 0 ? <span className="pill flush ok">Paid</span> : b.dueDate < todayIso() ? <span className="pill flush bad">Overdue</span> : <span className="pill flush plain">Due later</span>}</td></tr>)}
            {!d.bills.length && <tr><td colSpan="5" className="muted">No bills yet.</td></tr>}</tbody></table></section>

      <section className="card"><h2>Receipts</h2>
        <table><thead><tr><th>No.</th><th>Date</th><th>Paid by</th><th className="num">Amount</th><th>Status</th></tr></thead>
          <tbody>{d.payments.map((p) => <tr key={p.id}><td><Link to={`/portal/receipts/${p.id}`}>{p.receiptNo}</Link></td><td>{day(p.date)}</td><td>{MODES[p.mode]}</td><td className="num">{p.kind === 'REFUND' ? '−' : ''}{rupees(p.amount)}</td>
            <td>{p.status !== 'VALID' ? <span className="pill flush bad">{p.status === 'BOUNCED' ? 'Bounced' : 'Cancelled'}</span> : p.clearancePending ? <span className="pill flush warn">Waiting for bank</span> : <span className="pill flush ok">{p.kind === 'REFUND' ? 'Refunded' : 'Received'}</span>}</td></tr>)}
            {!d.payments.length && <tr><td colSpan="5" className="muted">No receipts yet.</td></tr>}</tbody></table></section>
    </div>
  );
}

function Pay({ d, left, waiting, done }) {
  const next = d.bills.find((b) => b.balance > 0);
  const suggested = Math.min(left, Math.max(1, (d.overdue || (next ? next.balance + next.lateFee : left)) - waiting));
  const [amount, setAmount] = useState(String(suggested));
  const [reference, setReference] = useState('');
  const [paidOn, setPaidOn] = useState(todayIso());
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  const n = Number(amount);
  const ok = Number.isInteger(n) && n > 0 && n <= left;
  const link = `upi://pay?pa=${encodeURIComponent(d.upiId).replace('%40', '@')}&pn=${encodeURIComponent(d.upiName)}&am=${n}.00&cu=INR&tn=${encodeURIComponent('School fee')}`;
  const svg = useMemo(() => { if (!ok) return ''; const q = qrcode(0, 'M'); q.addData(unescape(encodeURIComponent(link)), 'Byte'); q.make(); return `data:image/svg+xml;utf8,${encodeURIComponent(q.createSvgTag({ cellSize: 5, margin: 20 }))}`; }, [link, ok]);
  const send = (e) => {
    e.preventDefault();
    attempt({ setBusy, setError, setMsg: () => {} }, async () => { await api.post('/portal/claims', { amount: n, reference, paidOn }); await done(); }, errorText);
  };
  return (
    <section className="card callout">
      <h2>Pay with UPI</h2>
      <label className="pay-amount">Amount (₹)<input type="number" min="1" max={left} step="1" value={amount} onChange={(e) => setAmount(e.target.value)} /></label>
      {!ok ? <p className="error">Enter a whole amount from ₹1 to {rupees(left)}.</p> : (
        <div className="pay">
          <div className="stack"><h3>1. Pay {rupees(n)}</h3><img className="qr" src={svg} alt={`UPI QR code to pay ${rupees(n)} to ${d.upiName}`} /><p className="muted">{d.upiName}<br />{d.upiId}</p><a className="btn ghost upi-app" href={link}>Open UPI app</a></div>
          <form className="stack" onSubmit={send}><h3>2. Tell the school</h3><p className="muted">After paying, copy the 12-digit UPI reference number (UTR) from your UPI app.</p>
            <label>UPI reference number<input inputMode="numeric" value={reference} onChange={(e) => setReference(e.target.value)} required /></label>
            <label>Paid on<input type="date" max={todayIso()} value={paidOn} onChange={(e) => setPaidOn(e.target.value)} required /></label>
            {error && <p className="error" role="alert">{error}</p>}
            <div className="row"><button className="btn" disabled={busy || reference.replace(/\s/g, '').length !== 12}>I have paid {rupees(n)}</button></div></form>
        </div>)}
      <p className="muted">The school checks the payment in its bank account, then makes the receipt. The oldest dues are settled first.</p>
    </section>
  );
}

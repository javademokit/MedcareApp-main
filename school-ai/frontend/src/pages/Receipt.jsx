import { useCallback, useEffect, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import api, { errorText } from '../api.js';
import { MODES, attempt, day, rupees } from '../money.jsx';

export default function Receipt() {
  const { id } = useParams();
  const [d, setD] = useState(null);
  const [error, setError] = useState('');
  const [msg, setMsg] = useState('');
  const [busy, setBusy] = useState(false);
  const load = useCallback(() => api.get(`/finance/payments/${id}`).then((r) => setD(r.data)).catch((e) => setError(errorText(e))), [id]);
  useEffect(() => { load(); }, [load]);
  useEffect(() => { if (!d) return undefined; const old = document.title; document.title = `${d.payment.kind === 'REFUND' ? 'Refund' : 'Receipt'} ${d.payment.receiptNo.replaceAll('/', '-')} ${d.payment.payerName}`; return () => { document.title = old; }; }, [d]);
  if (!d) return <div className="page"><h1>Receipt</h1>{error ? <p className="error">{error}</p> : <p className="muted">Loading…</p>}</div>;
  const p = d.payment;
  const cancel = () => { const reason = window.prompt('Reason for cancelling. The receipt keeps its number and the dues open again.'); if (reason) attempt({ setBusy, setError, setMsg }, async () => { await api.post(`/finance/payments/${id}/cancel`, { reason }); await load(); return 'Cancelled.'; }, errorText); };
  return (
    <div className="page sheets">
      <div className="row between no-print">
        {p.studentId ? <Link to={`/fees/student/${p.studentId}`}>Back to fee account</Link> : <Link to={`/admissions/${p.applicationId}`}>Back to application</Link>}
        <div className="row">{p.status === 'VALID' && <button className="link danger" disabled={busy} onClick={cancel}>Cancel this {p.kind === 'REFUND' ? 'refund' : 'receipt'}</button>}<button className="btn" onClick={() => window.print()}>Print or save PDF</button></div>
      </div>
      {msg && <p className="ok-text no-print" role="status">{msg}</p>}{error && <p className="error no-print" role="alert">{error}</p>}
      <div className={`receipts${p.parts.length > 7 ? ' long' : ''}`}><Copy d={d} label="Parent copy" /><Copy d={d} label="School copy" /></div>
    </div>
  );
}

export function Copy({ d, label }) {
  const p = d.payment;
  const refund = p.kind === 'REFUND';
  return (
    <article className="receipt">
      {p.status !== 'VALID' && <div className="watermark" aria-hidden="true">{p.status === 'BOUNCED' ? 'BOUNCED' : 'CANCELLED'}</div>}
      <header><div><h2>{d.school.schoolName}</h2><p>{[d.school.address, d.school.phone && `Phone ${d.school.phone}`].filter(Boolean).join('  |  ')}</p></div><div className="right"><h3>{refund ? 'Refund voucher' : 'Fee receipt'}</h3><p>{label}</p></div></header>
      <dl><div><dt>No.</dt><dd>{p.receiptNo}</dd></div><div><dt>Date</dt><dd>{day(p.date)}</dd></div><div><dt>Student</dt><dd>{p.payerName}</dd></div><div><dt>Class</dt><dd>{p.className}</dd></div>
        <div><dt>Admission no.</dt><dd>{p.admissionNo || '—'}</dd></div><div><dt>{refund ? 'Refunded by' : 'Paid by'}</dt><dd>{MODES[p.mode]}{p.reference && `, ${p.reference}`}{p.bank && `, ${p.bank}`}</dd></div></dl>
      <table><thead><tr><th>Fee</th><th>Bill</th><th className="num">Amount</th></tr></thead>
        <tbody>{p.parts.map((x, i) => <tr key={i}><td>{refund ? p.note : x.head}</td><td>{x.term}{x.billNo && ` (${x.billNo})`}</td><td className="num">{rupees(x.amount)}</td></tr>)}</tbody>
        <tfoot><tr><th colSpan="2">Total</th><th className="num">{rupees(p.amount)}</th></tr></tfoot></table>
      <p><b>{d.amountInWords}</b></p>
      {p.kind === 'FEE' && <p>Balance after this payment: {rupees(p.balanceAfter)}</p>}
      {p.waiverReason && <p>Late fee waived: {p.waiverReason}</p>}
      {(p.mode === 'CHEQUE' || p.mode === 'DD') && !refund && <p>{p.clearancePending ? 'Valid only after the bank clears the cheque or draft.' : p.status === 'VALID' ? 'Cleared by the bank.' : ''}</p>}
      {p.closedReason && <p>{p.status === 'BOUNCED' ? 'Bounced' : 'Cancelled'} on {day(p.closedAt)}: {p.closedReason}</p>}
      <footer><span>{p.kind === 'APPLICATION' && 'This fee does not guarantee admission.'}</span><span className="sign">Cashier</span></footer>
    </article>
  );
}

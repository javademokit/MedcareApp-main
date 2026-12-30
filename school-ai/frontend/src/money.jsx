export const rupees = (n) => `₹${Number(n || 0).toLocaleString('en-IN')}`;
export const day = (d) => (d ? new Date(`${d.slice(0, 10)}T00:00:00`).toLocaleDateString('en-IN', { day: '2-digit', month: 'short', year: 'numeric' }) : '—');
export const todayIso = () => new Date().toLocaleDateString('en-CA');

export const MODES = { CASH: 'Cash', UPI: 'UPI', CARD: 'Card', BANK: 'Bank transfer', CHEQUE: 'Cheque', DD: 'Demand draft' };
export const CATEGORY = { GENERAL: 'General', SIBLING: 'Sibling in school', STAFF: 'Staff child', RTE: 'RTE (free seat)' };

const newId = () => (crypto.randomUUID ? crypto.randomUUID() : `${Date.now()}-${Math.random().toString(36).slice(2)}`);
/** Each form gets one id. The server uses it to ignore a repeated click. */
export const newPayment = (amount = '') => ({ requestId: newId(), amount, mode: 'UPI', reference: '', bank: '', date: todayIso(), note: '' });
export const paymentReady = (p) => Number(p.amount) > 0 && (p.mode === 'CASH' || p.reference.trim());
export const paymentBody = (p) => ({ ...p, amount: Number(p.amount) });

export function PaymentFields({ value, onChange, fixedAmount, dateLabel = 'Received on' }) {
  const set = (k) => (e) => onChange({ ...value, [k]: e.target.value });
  const paper = value.mode === 'CHEQUE' || value.mode === 'DD';
  return (
    <div className="fields">
      <label>Amount (₹){fixedAmount != null ? <input value={fixedAmount} disabled /> : <input type="number" min="1" step="1" value={value.amount} onChange={set('amount')} />}</label>
      <label>Paid by<select value={value.mode} onChange={set('mode')}>{Object.entries(MODES).map(([k, v]) => <option key={k} value={k}>{v}</option>)}</select></label>
      {value.mode !== 'CASH' && <label>{paper ? 'Cheque or draft no.' : 'Transaction reference'}<input value={value.reference} onChange={set('reference')} /></label>}
      {paper && <label>Bank<input value={value.bank} onChange={set('bank')} /></label>}
      <label>{dateLabel}<input type="date" max={todayIso()} value={value.date} onChange={set('date')} /></label>
    </div>
  );
}

export function BillTable({ bills }) {
  return (
    <table>
      <thead><tr><th>Bill</th><th>Due date</th><th>Fees</th><th className="num">Discount</th><th className="num">Amount</th></tr></thead>
      <tbody>{bills.map((b) => (
        <tr key={b.instalment}><td>{b.term}</td><td>{day(b.dueDate)}</td><td>{b.lines.map((l) => `${l.head} ${rupees(l.amount)}`).join(', ')}</td>
          <td className="num">{rupees(b.lines.reduce((n, l) => n + l.concession, 0))}</td><td className="num">{rupees(b.amount)}</td></tr>
      ))}</tbody>
    </table>
  );
}

/** Runs a save, shows its message or error, and stops double clicks. */
export async function attempt({ setBusy, setError, setMsg }, work, errorText) {
  setBusy(true); setError(''); setMsg('');
  try { const m = await work(); if (m) setMsg(m); return true; }
  catch (e) { setError(errorText(e)); return false; } finally { setBusy(false); }
}

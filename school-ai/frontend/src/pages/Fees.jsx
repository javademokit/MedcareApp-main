import { useCallback, useEffect, useState } from 'react';
import api, { errorText } from '../api.js';

const rupees = (n) => `₹${Number(n || 0).toLocaleString('en-IN')}`;

export default function Fees() {
  const [fees, setFees] = useState([]);
  const [students, setStudents] = useState([]);
  const [form, setForm] = useState({ studentId: '', term: 'Term 1', amount: '', dueDate: '' });
  const [pay, setPay] = useState({});
  const [error, setError] = useState('');
  const [msg, setMsg] = useState('');

  const load = useCallback(() => {
    api.get('/fees').then((r) => setFees(r.data)).catch((e) => setError(errorText(e)));
    api.get('/students').then((r) => setStudents(r.data)).catch(() => {});
  }, []);
  useEffect(load, [load]);

  const name = (id) => students.find((s) => s.id === id)?.name || 'Unknown student';

  const add = async (e) => {
    e.preventDefault(); setError(''); setMsg('');
    try {
      await api.post('/fees', { ...form, amount: Number(form.amount) });
      setForm({ ...form, amount: '' }); setMsg('Fee added.'); load();
    } catch (err) { setError(errorText(err)); }
  };

  const receive = async (f) => {
    setError(''); setMsg('');
    try {
      await api.post(`/fees/${f.id}/pay`, { amount: Number(pay[f.id] || f.amount - f.paid) });
      setPay({ ...pay, [f.id]: '' }); setMsg('Payment recorded.'); load();
    } catch (err) { setError(errorText(err)); }
  };

  const today = new Date().toLocaleDateString('en-CA');
  const sorted = [...fees].sort((a, b) => (b.amount - b.paid > 0) - (a.amount - a.paid > 0) || (a.dueDate || '').localeCompare(b.dueDate || ''));

  return (
    <div className="page">
      <h1>Fees</h1>
      <form className="card form" onSubmit={add}>
        <h2>Add a fee</h2>
        <div className="fields">
          <label>Student<select value={form.studentId} onChange={(e) => setForm({ ...form, studentId: e.target.value })} required>
            <option value="">Choose</option>{students.map((s) => <option key={s.id} value={s.id}>{s.name} ({s.className} {s.section})</option>)}</select></label>
          <label>Term<input value={form.term} onChange={(e) => setForm({ ...form, term: e.target.value })} /></label>
          <label>Amount (₹)<input type="number" min="1" value={form.amount} onChange={(e) => setForm({ ...form, amount: e.target.value })} required /></label>
          <label>Due date<input type="date" value={form.dueDate} onChange={(e) => setForm({ ...form, dueDate: e.target.value })} required /></label>
        </div>
        <div className="row"><button className="btn" type="submit">Add fee</button>{msg && <span className="ok-text">{msg}</span>}{error && <span className="error">{error}</span>}</div>
      </form>
      <section className="card">
        <h2>Dues and payments</h2>
        <table>
          <thead><tr><th>Student</th><th>Term</th><th>Due date</th><th className="num">Amount</th><th className="num">Paid</th><th className="num">Balance</th><th>Receive payment</th></tr></thead>
          <tbody>
            {sorted.map((f) => {
              const bal = f.amount - f.paid;
              return (
                <tr key={f.id}><td>{name(f.studentId)}</td><td>{f.term}</td>
                  <td>{f.dueDate}{bal > 0 && f.dueDate < today && <span className="pill warn">Late</span>}</td>
                  <td className="num">{rupees(f.amount)}</td><td className="num">{rupees(f.paid)}</td><td className="num">{rupees(bal)}</td>
                  <td>{bal > 0 ? <span className="row"><input type="number" min="1" max={bal} placeholder={String(bal)} value={pay[f.id] ?? ''} onChange={(e) => setPay({ ...pay, [f.id]: e.target.value })} style={{ width: 90 }} aria-label="Amount received" /><button className="btn sm" onClick={() => receive(f)}>Receive</button></span> : <span className="pill ok">Paid</span>}</td></tr>
              );
            })}
            {sorted.length === 0 && <tr><td colSpan="7" className="muted">No fees yet.</td></tr>}
          </tbody>
        </table>
      </section>
    </div>
  );
}

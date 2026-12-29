import { useEffect, useState } from 'react';
import api, { errorText } from '../api.js';

const MONTHS = ['January', 'February', 'March', 'April', 'May', 'June', 'July', 'August', 'September', 'October', 'November', 'December'];

export default function SchoolDetails() {
  const [form, setForm] = useState(null);
  const [error, setError] = useState('');
  const [msg, setMsg] = useState('');
  useEffect(() => { api.get('/academics/settings').then((r) => setForm(r.data)).catch((e) => setError(errorText(e))); }, []);
  const set = (k) => (e) => { setForm({ ...form, [k]: e.target.value }); setMsg(''); };
  const save = async (e) => {
    e.preventDefault(); setError(''); setMsg('');
    try {
      const r = await api.put('/academics/settings', { ...form, passPercent: Number(form.passPercent), compartmentMax: Number(form.compartmentMax), yearStartMonth: Number(form.yearStartMonth), semester2StartMonth: Number(form.semester2StartMonth) });
      setForm(r.data); setMsg('Saved.');
    } catch (err) { setError(errorText(err)); }
  };
  const month = (k, label) => <label>{label}<select value={form[k]} onChange={set(k)}>{MONTHS.map((m, i) => <option key={m} value={i + 1}>{m}</option>)}</select></label>;

  if (!form) return <div className="page"><h1>School details</h1>{error ? <p className="error">{error}</p> : <p className="muted">Loading…</p>}</div>;
  return (
    <div className="page">
      <h1>School details</h1>
      <form className="card form" onSubmit={save}>
        <h2>Printed on every marksheet</h2>
        <div className="fields">
          <label>School name<input value={form.schoolName} onChange={set('schoolName')} required /></label>
          <label>Address<input value={form.address || ''} onChange={set('address')} /></label>
          <label>Board and affiliation no.<input value={form.affiliation || ''} onChange={set('affiliation')} /></label>
          <label>Phone<input value={form.phone || ''} onChange={set('phone')} inputMode="tel" /></label>
        </div>
        <h2>Result rules</h2>
        <div className="fields">
          <label>Pass mark in each subject (%)<input type="number" min="1" max="100" step="any" value={form.passPercent} onChange={set('passPercent')} required /></label>
          <label>Compartment when failed subjects are up to<input type="number" min="0" max="10" value={form.compartmentMax} onChange={set('compartmentMax')} required /></label>
          {month('yearStartMonth', 'Semester 1 starts in')}
          {month('semester2StartMonth', 'Semester 2 starts in')}
        </div>
        <p className="muted">Set compartment to 0 to mark any failed subject as Fail. Published results keep the pass rules they were published with.</p>
        <div className="row"><button className="btn" type="submit">Save</button>{msg && <span className="ok-text" role="status">{msg}</span>}{error && <span className="error" role="alert">{error}</span>}</div>
      </form>
    </div>
  );
}

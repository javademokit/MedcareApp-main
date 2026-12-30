import { useCallback, useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import api, { errorText } from '../api.js';

const blank = { admissionNo: '', name: '', className: '', section: '', dateOfBirth: '', motherName: '', guardianName: '', guardianPhone: '' };

export default function Students() {
  const [rows, setRows] = useState([]);
  const [form, setForm] = useState(blank);
  const [q, setQ] = useState('');
  const [error, setError] = useState('');
  const [msg, setMsg] = useState('');
  const [access, setAccess] = useState({});
  const [pin, setPin] = useState(null);

  const load = useCallback(() => {
    api.get('/students').then((r) => setRows(r.data)).catch((e) => setError(errorText(e)));
    api.get('/student-access').then((r) => setAccess(Object.fromEntries(r.data.map((a) => [a.studentId, a])))).catch((e) => setError(errorText(e)));
  }, []);
  useEffect(load, [load]);

  const set = (k) => (e) => setForm({ ...form, [k]: e.target.value });

  const save = async (e) => {
    e.preventDefault();
    setError(''); setMsg('');
    try {
      await api.post('/students', form);
      setForm(blank); setMsg('Student added.'); load();
    } catch (err) { setError(errorText(err)); }
  };

  const remove = async (s) => {
    if (!window.confirm(`Delete ${s.name}? Their attendance, fees and marks stay in the records.`)) return;
    try { await api.delete(`/students/${s.id}`); load(); } catch (err) { setError(errorText(err)); }
  };

  const newPin = async (s) => {
    if (access[s.id] && !window.confirm(`Make a new PIN for ${s.name}? The old PIN stops working.`)) return;
    setError(''); setMsg('');
    try { const r = await api.post(`/student-access/${s.id}`); setPin(r.data); load(); window.scrollTo(0, 0); } catch (err) { setPin(null); setError(errorText(err)); }
  };

  const shown = rows.filter((s) => `${s.name} ${s.admissionNo} ${s.className}${s.section}`.toLowerCase().includes(q.toLowerCase()));

  return (
    <div className="page">
      <h1>Students</h1>
      {pin && <section className="card callout" role="status">
        <h2>Student login for {pin.name}</h2>
        <dl className="facts"><div><dt>Page</dt><dd>{window.location.origin}/portal</dd></div><div><dt>Admission number</dt><dd>{pin.admissionNo}</dd></div><div><dt>PIN</dt><dd><strong>{pin.pin}</strong></dd></div></dl>
        <p className="muted">Give this to the student or parent now. The PIN cannot be shown again, but you can make a new one.</p>
        <div className="row"><button className="btn ghost sm" onClick={() => setPin(null)}>Done</button></div>
      </section>}
      <form className="card form" onSubmit={save}>
        <h2>Add a student</h2>
        <p className="muted">Use this for students who are already in the school. For a new child, start in <Link to="/admissions">Admissions</Link>.</p>
        <div className="fields">
          <label>Admission no.<input value={form.admissionNo} onChange={set('admissionNo')} /></label>
          <label>Name<input value={form.name} onChange={set('name')} required /></label>
          <label>Class<input value={form.className} onChange={set('className')} required placeholder="8" /></label>
          <label>Section<input value={form.section} onChange={set('section')} placeholder="A" /></label>
          <label>Date of birth<input type="date" value={form.dateOfBirth} onChange={set('dateOfBirth')} /></label>
          <label>Mother<input value={form.motherName} onChange={set('motherName')} /></label>
          <label>Father or guardian<input value={form.guardianName} onChange={set('guardianName')} /></label>
          <label>Parent mobile<input value={form.guardianPhone} onChange={set('guardianPhone')} inputMode="tel" /></label>
        </div>
        <div className="row"><button className="btn" type="submit">Add student</button>{msg && <span className="ok-text">{msg}</span>}{error && <span className="error">{error}</span>}</div>
      </form>
      <section className="card">
        <div className="row between"><h2>{rows.length} students</h2><input className="search" placeholder="Search name, class or admission no." value={q} onChange={(e) => setQ(e.target.value)} /></div>
        <table>
          <thead><tr><th>Adm. no.</th><th>Name</th><th>Class</th><th>Parent</th><th>Mobile</th><th /></tr></thead>
          <tbody>
            {shown.map((s) => (
              <tr key={s.id}><td>{s.admissionNo}</td><td>{s.name}{s.status === 'LEFT' && <span className="pill plain">Left</span>}{s.joinYear && s.status !== 'LEFT' && <span className="pill info">Joined for {s.joinYear}</span>}</td><td>{s.className} {s.section}</td><td>{s.guardianName}</td><td>{s.guardianPhone}</td>
                <td className="num nowrap"><Link to={`/students/${s.id}/results`}>Results</Link> <Link to={`/fees/student/${s.id}`}>Fees</Link> <button className="link" onClick={() => newPin(s)}>{access[s.id] ? 'New PIN' : 'Create login'}</button> <button className="link danger" onClick={() => remove(s)}>Delete</button></td></tr>
            ))}
            {shown.length === 0 && <tr><td colSpan="6" className="muted">No students found.</td></tr>}
          </tbody>
        </table>
      </section>
    </div>
  );
}

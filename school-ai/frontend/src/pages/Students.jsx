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

  const load = useCallback(() => {
    api.get('/students').then((r) => setRows(r.data)).catch((e) => setError(errorText(e)));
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

  const shown = rows.filter((s) => `${s.name} ${s.admissionNo} ${s.className}${s.section}`.toLowerCase().includes(q.toLowerCase()));

  return (
    <div className="page">
      <h1>Students</h1>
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
                <td className="num nowrap"><Link to={`/students/${s.id}/results`}>Results</Link> <Link to={`/fees/student/${s.id}`}>Fees</Link> <button className="link danger" onClick={() => remove(s)}>Delete</button></td></tr>
            ))}
            {shown.length === 0 && <tr><td colSpan="6" className="muted">No students found.</td></tr>}
          </tbody>
        </table>
      </section>
    </div>
  );
}

import { useEffect, useMemo, useState } from 'react';
import api, { errorText } from '../api.js';
import { currentStudents } from '../terms.jsx';

const today = () => new Date().toLocaleDateString('en-CA');

export default function Attendance() {
  const [students, setStudents] = useState([]);
  const [date, setDate] = useState(today());
  const [cls, setCls] = useState('');
  const [present, setPresent] = useState({});
  const [error, setError] = useState('');
  const [msg, setMsg] = useState('');

  useEffect(() => { currentStudents().then(setStudents).catch((e) => setError(errorText(e))); }, []);

  const classes = useMemo(() => [...new Set(students.map((s) => `${s.className} ${s.section}`.trim()))].sort(), [students]);
  useEffect(() => { if (!cls && classes.length) setCls(classes[0]); }, [classes, cls]);

  const list = useMemo(() => students.filter((s) => `${s.className} ${s.section}`.trim() === cls), [students, cls]);

  useEffect(() => {
    if (!list.length) return;
    api.get('/attendance', { params: { date } }).then((r) => {
      const saved = Object.fromEntries(r.data.map((x) => [x.studentId, x.present]));
      setPresent(Object.fromEntries(list.map((s) => [s.id, s.id in saved ? saved[s.id] : true])));
      setMsg(r.data.length ? 'Showing attendance already saved for this day.' : '');
    }).catch((e) => setError(errorText(e)));
  }, [date, list]);

  const save = async () => {
    setError(''); setMsg('');
    try {
      const marks = list.map((s) => ({ studentId: s.id, present: !!present[s.id] }));
      await api.post('/attendance', { date, marks });
      setMsg(`Saved attendance for ${marks.length} students.`);
    } catch (e) { setError(errorText(e)); }
  };

  const absent = list.filter((s) => present[s.id] === false).length;

  return (
    <div className="page">
      <h1>Attendance</h1>
      <div className="card">
        <div className="row">
          <label className="inline">Date<input type="date" value={date} max={today()} onChange={(e) => setDate(e.target.value)} /></label>
          <label className="inline">Class<select value={cls} onChange={(e) => setCls(e.target.value)}>{classes.map((c) => <option key={c}>{c}</option>)}</select></label>
          <button className="btn ghost" onClick={() => setPresent(Object.fromEntries(list.map((s) => [s.id, true])))}>All present</button>
        </div>
        <table>
          <thead><tr><th>Name</th><th>Adm. no.</th><th className="num">Present</th></tr></thead>
          <tbody>
            {list.map((s) => (
              <tr key={s.id}><td>{s.name}</td><td>{s.admissionNo}</td>
                <td className="num"><input type="checkbox" aria-label={`${s.name} present`} checked={!!present[s.id]} onChange={(e) => setPresent({ ...present, [s.id]: e.target.checked })} /></td></tr>
            ))}
            {list.length === 0 && <tr><td colSpan="3" className="muted">Add students first.</td></tr>}
          </tbody>
        </table>
        <div className="row"><button className="btn" onClick={save} disabled={!list.length}>Save attendance</button><span className="muted">{absent} absent</span>{msg && <span className="ok-text">{msg}</span>}{error && <span className="error">{error}</span>}</div>
      </div>
    </div>
  );
}

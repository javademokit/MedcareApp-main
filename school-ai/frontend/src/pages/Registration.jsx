import { useCallback, useEffect, useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import api, { errorText } from '../api.js';
import useLive from '../live.js';
import { classLabel, useTerm } from '../terms.jsx';

export default function Registration() {
  const term = useTerm();
  const { year, semester, current, classes } = term;
  const [data, setData] = useState(null);
  const [ticked, setTicked] = useState({});
  const [rolls, setRolls] = useState({});
  const [dirty, setDirty] = useState(false);
  const [error, setError] = useState('');
  const [msg, setMsg] = useState('');
  const [busy, setBusy] = useState(false);

  const cls = current?.className;
  const sec = current?.section;
  const sem = semester === 2 ? 2 : 1;

  const load = useCallback(() => {
    if (cls === undefined || !year) return undefined;
    let stale = false;
    api.get('/registrations', { params: { year, semester: sem, className: cls, section: sec } }).then((r) => {
      if (stale) return;
      setData(r.data);
      setTicked(Object.fromEntries(r.data.rows.map((x) => [x.studentId, true])));
      setRolls(Object.fromEntries(r.data.rows.map((x) => [x.studentId, x.rollNo ?? ''])));
      setDirty(false);
    }).catch((e) => { if (!stale) setError(errorText(e)); });
    return () => { stale = true; };
  }, [year, sem, cls, sec]);
  useEffect(() => { setData(null); setError(''); setMsg(''); return load(); }, [load]);
  useLive((c) => { if (!dirty && !busy && c.year === year) load(); });

  const rows = data?.rows || [];
  const registered = useMemo(() => rows.filter((r) => r.registered).length, [rows]);
  const chosen = rows.filter((r) => r.registered || ticked[r.studentId]);

  const run = async (work, done) => {
    setError(''); setMsg(''); setBusy(true);
    try { const r = await work(); setMsg(done(r?.data)); load(); }
    catch (e) { setError(errorText(e)); } finally { setBusy(false); }
  };

  const save = () => run(
    () => api.post('/registrations', { year, semester: sem, className: cls, section: sec,
      entries: chosen.map((r) => ({ studentId: r.studentId, rollNo: rolls[r.studentId] === '' ? null : Number(rolls[r.studentId]) })) }),
    (d) => (d.created ? `Registered ${d.created} students.` : 'Roll numbers saved.'),
  );
  const carry = () => run(
    () => api.post('/registrations/carry-forward', { year, className: cls, section: sec }),
    (d) => (d.created ? `Registered ${d.created} students from semester 1.` : 'Everyone from semester 1 is already registered.'),
  );
  const remove = (r) => {
    if (!window.confirm(`Remove ${r.name} from semester ${sem}, ${year}?`)) return;
    run(() => api.delete('/registrations', { params: { year, semester: sem, studentId: r.studentId } }), () => `${r.name} removed.`);
  };

  return (
    <div className="page">
      <h1>Registration</h1>
      <p className="muted">Register each class for a year and semester. Only registered students get marks and a marksheet.</p>
      <div className="card">
        <div className="row">
          <label className="inline">Academic year<select value={year} onChange={(e) => term.set({ year: e.target.value })}>{term.years.map((y) => <option key={y}>{y}</option>)}</select></label>
          <div className="seg" role="group" aria-label="Semester">
            {[1, 2].map((s) => <button key={s} type="button" aria-pressed={sem === s} onClick={() => term.set({ semester: s })}>Semester {s}</button>)}
          </div>
        </div>
        <table>
          <thead><tr><th>Class</th><th className="num">Students now</th><th className="num">Semester 1</th><th className="num">Semester 2</th><th>Results published</th></tr></thead>
          <tbody>
            {classes.map((c) => (
              <tr key={classLabel(c)} className={c === current ? 'is-chosen' : ''}>
                <td><button className="link" onClick={() => term.set({ class: classLabel(c) })}>{classLabel(c)}</button></td>
                <td className="num">{c.students}</td><td className="num">{c.semester1}</td><td className="num">{c.semester2}</td>
                <td>{[1, 2].filter((s) => c[`published${s}`]).map((s) => <span key={s} className="pill ok">Semester {s}</span>)}{!c.published1 && !c.published2 && <span className="muted">None yet</span>}</td>
              </tr>
            ))}
            {term.loaded && classes.length === 0 && <tr><td colSpan="5" className="muted">No classes yet. <Link to="/students">Add students</Link> first.</td></tr>}
          </tbody>
        </table>
        {term.error && <p className="error">{term.error}</p>}
      </div>

      {current && (
        <section className="card">
          <div className="row between">
            <h2>Class {classLabel(current)}, semester {sem}, {year}</h2>
            <span className="muted">{registered} of {rows.length} registered</span>
          </div>
          {data?.published && <p className="note">This result is published, so registration is locked. Reopen it on the <Link to={`/results?year=${year}&semester=${sem}&class=${encodeURIComponent(classLabel(current))}`}>Results page</Link> to make changes.</p>}
          <table>
            <thead><tr><th style={{ width: 70 }}>Register</th><th style={{ width: 110 }}>Roll no.</th><th>Name</th><th>Adm. no.</th><th>Status</th><th /></tr></thead>
            <tbody>
              {rows.map((r) => (
                <tr key={r.studentId}>
                  <td><input type="checkbox" aria-label={`Register ${r.name}`} disabled={r.registered || data.published} checked={r.registered || !!ticked[r.studentId]} onChange={(e) => { setTicked({ ...ticked, [r.studentId]: e.target.checked }); setDirty(true); }} /></td>
                  <td><input type="number" min="1" placeholder="Auto" aria-label={`${r.name} roll number`} disabled={data.published} value={rolls[r.studentId] ?? ''} onChange={(e) => { setRolls({ ...rolls, [r.studentId]: e.target.value }); setDirty(true); }} style={{ width: 80 }} /></td>
                  <td>{r.name}</td><td>{r.admissionNo}</td>
                  <td>{r.registered ? <span className="pill ok flush">Registered</span> : <span className="pill plain flush">Not registered</span>}</td>
                  <td className="num">{r.registered && !data.published && <button className="link danger" onClick={() => remove(r)}>Remove</button>}</td>
                </tr>
              ))}
              {data && rows.length === 0 && <tr><td colSpan="6" className="muted">No students in this class for this semester.</td></tr>}
            </tbody>
          </table>
          <div className="row">
            <button className="btn" onClick={save} disabled={busy || !data || data.published || !chosen.length || (registered === chosen.length && !dirty)}>
              {chosen.length > registered ? `Register ${chosen.length - registered} students` : 'Save roll numbers'}
            </button>
            {sem === 2 && <button className="btn ghost" onClick={carry} disabled={busy || !data || data.published || !current.semester1}>Copy from semester 1</button>}
            {msg && <span className="ok-text" role="status">{msg}</span>}{error && <span className="error" role="alert">{error}</span>}
          </div>
          <p className="muted">Leave a roll number empty to give the next number in name order.</p>
        </section>
      )}
    </div>
  );
}

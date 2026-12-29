import { useCallback, useEffect, useState } from 'react';
import api, { errorText } from '../../api.js';

const STARTER = ['English', 'Hindi', 'Maths', 'Science', 'Social Science'];
const row = (name = '') => ({ name, internalMax: 20, examMax: 80 });

export default function Subjects({ section, onDirty, onSaved }) {
  const { year, semester, className } = section;
  const [rows, setRows] = useState(null);
  const [error, setError] = useState('');
  const [msg, setMsg] = useState('');
  const [busy, setBusy] = useState(false);

  const load = useCallback((y, s) => api.get('/academics/subjects', { params: { year: y, semester: s, className } }).then((r) => r.data.subjects), [className]);
  useEffect(() => {
    let stale = false;
    load(year, semester).then((s) => { if (!stale) setRows(s); }).catch((e) => { if (!stale) setError(errorText(e)); });
    return () => { stale = true; };
  }, [load, year, semester]);

  const change = (next) => { setRows(next); setMsg(''); onDirty(true); };
  const edit = (i, k) => (e) => change(rows.map((r, n) => (n === i ? { ...r, [k]: e.target.value } : r)));

  const save = async () => {
    setError(''); setMsg(''); setBusy(true);
    try {
      const r = await api.put('/academics/subjects', { year, semester, className,
        subjects: rows.filter((x) => x.name.trim()).map((x) => ({ name: x.name, internalMax: Number(x.internalMax || 0), examMax: Number(x.examMax || 0) })) });
      setRows(r.data.subjects); setMsg('Subjects saved.'); onDirty(false);
    } catch (e) { setError(errorText(e)); } finally { setBusy(false); }
  };

  const copyOther = async () => {
    setError('');
    try {
      const other = await load(year, semester === 1 ? 2 : 1);
      if (other.length) change(other); else setError(`Semester ${semester === 1 ? 2 : 1} has no subjects to copy.`);
    } catch (e) { setError(errorText(e)); }
  };

  if (!rows) return <section className="card">{error ? <p className="error">{error}</p> : <p className="muted">Loading…</p>}</section>;
  return (
    <section className="card">
      <h2>Subjects for class {className}, semester {semester}</h2>
      <p className="muted">All sections of class {className} share this list. Set internal marks to 0 if a subject has only an exam.</p>
      {rows.length > 0 && (
        <table className="narrow">
          <thead><tr><th>Subject</th><th>Internal marks</th><th>Exam marks</th><th className="num">Total</th><th /></tr></thead>
          <tbody>
            {rows.map((r, i) => (
              <tr key={i}>
                <td><input value={r.name} maxLength="40" onChange={edit(i, 'name')} aria-label="Subject name" /></td>
                <td><input type="number" min="0" value={r.internalMax} onChange={edit(i, 'internalMax')} style={{ width: 90 }} aria-label={`${r.name} internal maximum`} /></td>
                <td><input type="number" min="1" value={r.examMax} onChange={edit(i, 'examMax')} style={{ width: 90 }} aria-label={`${r.name} exam maximum`} /></td>
                <td className="num">{Number(r.internalMax || 0) + Number(r.examMax || 0)}</td>
                <td className="num"><button className="link danger" onClick={() => change(rows.filter((_, n) => n !== i))}>Remove</button></td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
      <div className="row">
        <button className="btn ghost" onClick={() => change([...rows, row()])}>Add subject</button>
        {rows.length === 0 && <button className="btn ghost" onClick={() => change(STARTER.map(row))}>Add 5 common subjects</button>}
        <button className="btn ghost" onClick={copyOther}>Copy from semester {semester === 1 ? 2 : 1}</button>
      </div>
      <div className="row">
        <button className="btn" onClick={save} disabled={busy || !rows.length}>Save subjects</button>
        {msg && <><span className="ok-text" role="status">{msg}</span><button className="link" onClick={onSaved}>Enter marks</button></>}
        {error && <span className="error" role="alert">{error}</span>}
      </div>
    </section>
  );
}

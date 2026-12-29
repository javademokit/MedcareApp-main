import { useCallback, useEffect, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import api, { errorText } from '../../api.js';
import useLive from '../../live.js';

const cellId = (student, subject, part) => `${student}|${subject}|${part}`;
const isAbsent = (v) => /^ab?$/i.test(String(v).trim());

export default function MarksGrid({ section, onDirty, onSubjects }) {
  const { year, semester, className } = section;
  const [data, setData] = useState(null);
  const [cells, setCells] = useState({});
  const [changed, setChanged] = useState({});
  const [error, setError] = useState('');
  const [msg, setMsg] = useState('');
  const [stale, setStale] = useState(false);
  const [busy, setBusy] = useState(false);
  const saving = useRef(false);
  const table = useRef(null);
  const dirty = Object.keys(changed).length > 0;

  useEffect(() => { onDirty(dirty); }, [dirty, onDirty]);
  useEffect(() => {
    if (!dirty) return undefined;
    const warn = (e) => e.preventDefault();
    window.addEventListener('beforeunload', warn);
    return () => window.removeEventListener('beforeunload', warn);
  }, [dirty]);

  const load = useCallback(async () => {
    try {
      const { data: d } = await api.get('/results', { params: section });
      const next = {};
      d.rows.forEach((r) => r.outcome.lines.forEach((l) => {
        next[cellId(r.studentId, l.subject, 'internal')] = l.internal ?? '';
        next[cellId(r.studentId, l.subject, 'exam')] = l.absent ? 'AB' : l.exam ?? '';
      }));
      setData(d); setCells(next); setChanged({}); setStale(false);
    } catch (e) { setError(errorText(e)); }
  }, [year, semester, className, section.section]); // eslint-disable-line
  useEffect(() => { load(); }, [load]);
  useLive((c) => {
    if (saving.current || c.year !== year || c.semester !== semester || c.className !== className || (c.section != null && c.section !== section.section)) return;
    if (dirty) setStale(true); else load();
  });

  const set = (student, subject, part) => (e) => {
    setCells({ ...cells, [cellId(student, subject, part)]: e.target.value });
    setChanged({ ...changed, [`${student}|${subject}`]: { student, subject } });
    setMsg('');
  };
  const bad = (v, max, part) => {
    if (String(v).trim() === '' || (part === 'exam' && isAbsent(v))) return false;
    const n = Number(v);
    return !Number.isFinite(n) || n < 0 || n > max;
  };
  const invalid = !!data && data.rows.some((r) => data.subjects.some((s) => bad(cells[cellId(r.studentId, s.name, 'internal')] ?? '', s.internalMax, 'internal')
    || bad(cells[cellId(r.studentId, s.name, 'exam')] ?? '', s.examMax, 'exam')));

  // Enter and the up and down arrows move through a column, like a spreadsheet.
  const move = (e) => {
    const step = e.key === 'Enter' || e.key === 'ArrowDown' ? 1 : e.key === 'ArrowUp' ? -1 : 0;
    if (!step || !e.target.dataset.col) return;
    e.preventDefault();
    const next = table.current.querySelector(`[data-col="${e.target.dataset.col}"][data-row="${Number(e.target.dataset.row) + step}"]`);
    if (next) { next.focus(); next.select(); }
  };

  const save = async () => {
    setError(''); setMsg(''); setBusy(true); saving.current = true;
    const num = (v) => (String(v ?? '').trim() === '' ? null : Number(v));
    const marks = Object.values(changed).map(({ student, subject }) => {
      const exam = cells[cellId(student, subject, 'exam')] ?? '';
      const absent = isAbsent(exam);
      return { studentId: student, subject, internal: num(cells[cellId(student, subject, 'internal')]), exam: absent ? null : num(exam), absent };
    });
    try {
      await api.post('/results/marks', { ...section, marks });
      await load();
      setMsg('Marks saved.');
    } catch (e) { setError(errorText(e)); } finally { setBusy(false); saving.current = false; }
  };

  if (!data) return <section className="card">{error ? <p className="error">{error}</p> : <p className="muted">Loading…</p>}</section>;
  if (!data.rows.length) return <section className="card"><p>No one is registered in this class for semester {semester}. <Link to={`/registration?year=${year}&semester=${semester}&class=${encodeURIComponent(`${className} ${section.section}`.trim())}`}>Register students</Link></p></section>;
  if (!data.subjects.length) return <section className="card"><p>Class {className} has no subjects for semester {semester}. <button className="link" onClick={onSubjects}>Set the subjects</button></p></section>;

  return (
    <section className="card">
      <div className="row between"><h2>Marks</h2><span className="muted">Type AB in the exam box for an absent student. Enter moves down.</span></div>
      {data.published && <p className="note">This result is published and locked. Reopen it on the Result tab to change marks.</p>}
      {stale && <p className="note">Someone else changed this class while you were typing. Saving keeps your changed boxes and leaves the rest. <button className="link" onClick={load}>Discard mine and reload</button></p>}
      <div className="scroll" ref={table} onKeyDown={move}>
        <table className="grid">
          <thead>
            <tr><th rowSpan="2">Roll</th><th rowSpan="2" className="stick">Name</th>{data.subjects.map((s) => <th key={s.name} colSpan={s.internalMax > 0 ? 2 : 1} className="group">{s.name}</th>)}</tr>
            <tr>{data.subjects.flatMap((s) => [s.internalMax > 0 && <th key={`${s.name}i`} className="group">Internal /{s.internalMax}</th>, <th key={`${s.name}e`} className={s.internalMax > 0 ? '' : 'group'}>Exam /{s.examMax}</th>])}</tr>
          </thead>
          <tbody>
            {data.rows.map((r, ri) => (
              <tr key={r.studentId}><td>{r.rollNo}</td><td className="stick">{r.name}</td>
                {data.subjects.flatMap((s) => [['internal', s.internalMax], ['exam', s.examMax]].filter(([, max]) => max > 0).map(([part, max]) => {
                  const id = cellId(r.studentId, s.name, part);
                  const v = cells[id] ?? '';
                  return (
                    <td key={id} className={part === 'internal' || !(s.internalMax > 0) ? 'group' : ''}>
                      <input className="mark" inputMode="decimal" autoComplete="off" value={v} disabled={data.published} aria-invalid={bad(v, max, part)}
                        aria-label={`${r.name}, ${s.name} ${part}, out of ${max}`} data-row={ri} data-col={`${s.name}-${part}`} onChange={set(r.studentId, s.name, part)} />
                    </td>
                  );
                }))}
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      <div className="row">
        <button className="btn" onClick={save} disabled={busy || !dirty || invalid || data.published}>Save marks</button>
        {invalid && <span className="error">Fix the red boxes. A mark is above the maximum or is not a number.</span>}
        {msg && <span className="ok-text" role="status">{msg}</span>}{error && <span className="error" role="alert">{error}</span>}
      </div>
    </section>
  );
}

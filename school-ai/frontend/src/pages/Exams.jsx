import { useEffect, useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import api, { errorText } from '../api.js';
import { currentStudents } from '../terms.jsx';

export default function Exams() {
  const [students, setStudents] = useState([]);
  const [exam, setExam] = useState('Term 1');
  const [subject, setSubject] = useState('Maths');
  const [max, setMax] = useState(100);
  const [cls, setCls] = useState('');
  const [scores, setScores] = useState({});
  const [error, setError] = useState('');
  const [msg, setMsg] = useState('');
  const [remark, setRemark] = useState(null);

  useEffect(() => { currentStudents().then(setStudents).catch((e) => setError(errorText(e))); }, []);
  const classes = useMemo(() => [...new Set(students.map((s) => `${s.className} ${s.section}`.trim()))].sort(), [students]);
  useEffect(() => { if (!cls && classes.length) setCls(classes[0]); }, [classes, cls]);
  const list = useMemo(() => students.filter((s) => `${s.className} ${s.section}`.trim() === cls), [students, cls]);

  useEffect(() => {
    api.get('/marks', { params: { exam } }).then((r) => {
      const next = {};
      r.data.filter((m) => m.subject === subject).forEach((m) => { next[m.studentId] = m.score; });
      setScores(next);
    }).catch((e) => setError(errorText(e)));
  }, [exam, subject]);

  const save = async () => {
    setError(''); setMsg('');
    const body = list.filter((s) => scores[s.id] !== undefined && scores[s.id] !== '')
      .map((s) => ({ studentId: s.id, exam, subject, score: Number(scores[s.id]), max: Number(max) }));
    try { await api.post('/marks', body); setMsg(`Saved ${body.length} marks.`); } catch (e) { setError(errorText(e)); }
  };

  const draft = async (s) => {
    setRemark({ student: s.name, text: 'Writing…' });
    try { const r = await api.post(`/ai/remark/${s.id}`); setRemark({ student: s.name, text: r.data.remark, source: r.data.source, facts: r.data.facts }); }
    catch (e) { setRemark({ student: s.name, text: errorText(e) }); }
  };

  return (
    <div className="page">
      <h1>Class tests</h1>
      <p className="muted">For unit tests and other informal tests. Enter semester marks on <Link to="/results">Results and marksheets</Link>.</p>
      <div className="card">
        <div className="row">
          <label className="inline">Exam<input value={exam} onChange={(e) => setExam(e.target.value)} /></label>
          <label className="inline">Subject<input value={subject} onChange={(e) => setSubject(e.target.value)} /></label>
          <label className="inline">Out of<input type="number" min="1" value={max} onChange={(e) => setMax(e.target.value)} style={{ width: 80 }} /></label>
          <label className="inline">Class<select value={cls} onChange={(e) => setCls(e.target.value)}>{classes.map((c) => <option key={c}>{c}</option>)}</select></label>
        </div>
        <table>
          <thead><tr><th>Name</th><th className="num">Marks</th><th>Report-card remark</th></tr></thead>
          <tbody>
            {list.map((s) => (
              <tr key={s.id}><td>{s.name}</td>
                <td className="num"><input type="number" min="0" max={max} value={scores[s.id] ?? ''} onChange={(e) => setScores({ ...scores, [s.id]: e.target.value })} style={{ width: 80 }} aria-label={`${s.name} marks`} /></td>
                <td><button className="link" onClick={() => draft(s)}>Draft with AI</button></td></tr>
            ))}
            {list.length === 0 && <tr><td colSpan="3" className="muted">Add students first.</td></tr>}
          </tbody>
        </table>
        <div className="row"><button className="btn" onClick={save} disabled={!list.length}>Save marks</button>{msg && <span className="ok-text">{msg}</span>}{error && <span className="error">{error}</span>}</div>
      </div>
      {remark && (
        <div className="card">
          <h2>Draft remark for {remark.student}</h2>
          <textarea rows="3" value={remark.text} onChange={(e) => setRemark({ ...remark, text: e.target.value })} />
          {remark.facts && <p className="muted">Based on: {remark.facts} {remark.source === 'template' ? 'Written from a template. Add an OpenAI key for AI wording.' : ''}</p>}
          <p className="muted">This is a draft. A teacher must read and edit it before it goes on a report card.</p>
        </div>
      )}
    </div>
  );
}

import { useCallback, useEffect, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import api, { errorText } from '../api.js';
import useLive from '../live.js';
import { RESULT_PILL, RESULT_TEXT } from '../terms.jsx';

export default function StudentResults() {
  const { id } = useParams();
  const [rows, setRows] = useState(null);
  const [name, setName] = useState('');
  const [error, setError] = useState('');
  const load = useCallback(() => { api.get(`/results/student/${id}`).then((r) => setRows(r.data)).catch((e) => setError(errorText(e))); }, [id]);
  useEffect(load, [load]);
  useEffect(() => { api.get('/students').then((r) => setName(r.data.find((s) => s.id === id)?.name || '')).catch(() => {}); }, [id]);
  useLive(load);

  return (
    <div className="page">
      <Link to="/students">Back to students</Link>
      <h1>{name || 'Student'}: results by semester</h1>
      <section className="card">
        {error && <p className="error">{error}</p>}
        <table>
          <thead><tr><th>Year</th><th>Semester</th><th>Class</th><th className="num">Roll</th><th className="num">%</th><th>Grade</th><th>Result</th><th className="num">Rank</th><th /></tr></thead>
          <tbody>
            {rows?.map((r) => (
              <tr key={`${r.year}${r.semester}`}><td>{r.year}</td><td>{r.semester}</td><td>{r.className} {r.section}</td><td className="num">{r.rollNo}</td>
                <td className="num">{r.percent ?? '—'}</td><td>{r.grade || '—'}</td><td><span className={`pill flush ${RESULT_PILL[r.result]}`}>{RESULT_TEXT[r.result]}</span>{!r.published && <span className="pill plain">Not published</span>}</td><td className="num">{r.rank ?? '—'}</td>
                <td className="nowrap"><Link to={`/marksheets?${new URLSearchParams({ year: r.year, semester: r.semester, student: id })}`}>Marksheet</Link>
                  {r.semester === 2 && <> <Link to={`/marksheets?${new URLSearchParams({ year: r.year, semester: 0, student: id })}`}>Full year</Link></>}</td></tr>
            ))}
            {rows?.length === 0 && <tr><td colSpan="9" className="muted">Not registered in any semester yet. <Link to="/registration">Go to Registration</Link></td></tr>}
          </tbody>
        </table>
      </section>
    </div>
  );
}

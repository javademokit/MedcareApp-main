import { useCallback, useEffect, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import api, { errorText } from '../api.js';
import useLive from '../live.js';
import { semesterName } from '../terms.jsx';

const SCALE = 'A1 above 90, A2 above 80, B1 above 70, B2 above 60, C1 above 50, C2 above 40, D pass, E below pass mark';
const day = (d) => (d ? new Date(`${d}T00:00:00`).toLocaleDateString('en-IN', { day: '2-digit', month: 'short', year: 'numeric' }) : '—');
const RESULT = { PASS: 'PASS', COMPARTMENT: 'COMPARTMENT', FAIL: 'FAIL', INCOMPLETE: 'INCOMPLETE' };

export default function Marksheets() {
  const [params] = useSearchParams();
  const year = params.get('year');
  const semester = Number(params.get('semester'));
  const student = params.get('student') || '';
  const [data, setData] = useState(null);
  const [error, setError] = useState('');

  const load = useCallback(() => {
    const q = student ? { studentId: student } : { className: params.get('class') || '', section: params.get('section') || '' };
    api.get('/results/marksheets', { params: { year, semester, ...q } }).then((r) => { setData(r.data); setError(''); }).catch((e) => setError(errorText(e)));
  }, [year, semester, student, params]);
  useEffect(load, [load]);
  useLive((c) => { if (c.type === 'settings' || c.year === year) load(); });

  // The document title becomes the suggested PDF file name.
  useEffect(() => {
    if (!data) return undefined;
    const old = document.title;
    const who = student ? data.marksheets[0]?.name : `Class ${data.className} ${data.section}`.trim();
    document.title = `Marksheet ${who} ${semesterName(semester)} ${year}`;
    return () => { document.title = old; };
  }, [data, student, semester, year]);

  if (error) return <div className="page"><h1>Marksheet</h1><p className="error">{error}</p></div>;
  if (!data) return <p className="muted">Loading…</p>;
  const back = `/results?${new URLSearchParams({ year, semester, class: `${data.className} ${data.section}`.trim() })}`;

  return (
    <div className="page sheets">
      <div className="row between no-print">
        <Link to={back}>Back to results</Link>
        <div className="row"><span className="muted">To get a PDF, choose “Save as PDF” in the print window.</span><button className="btn" onClick={() => window.print()} disabled={!data.marksheets.length}>Print or save PDF</button></div>
      </div>
      {!data.published && <p className="note no-print">This result is not published, so the marksheet is marked as a draft.</p>}
      {data.school.schoolName === 'Your School Name' && <p className="note no-print">Add your school name and address in <Link to="/school">School details</Link> before printing.</p>}
      {data.marksheets.map((m) => <Sheet key={m.studentId} m={m} d={data} />)}
      {!data.marksheets.length && <p className="muted">No one is registered in this class for this term.</p>}
    </div>
  );
}

export function Sheet({ m, d }) {
  const o = m.outcome;
  const full = d.semester === 0;
  const split = !full && o.lines.some((l) => l.internalMax > 0);
  const n = (v) => (v == null ? '—' : v);
  return (
    <article className="sheet">
      {!d.published && <div className="watermark" aria-hidden="true">DRAFT</div>}
      <header>
        <h2>{d.school.schoolName}</h2>
        {d.school.address && <p>{d.school.address}</p>}
        <p>{[d.school.affiliation, d.school.phone && `Phone ${d.school.phone}`].filter(Boolean).join('  |  ')}</p>
        <h3>{full ? 'Annual Marksheet' : `Semester ${d.semester} Marksheet`}</h3>
        <p>Academic year {d.year}{!d.published && ' (draft, not published)'}</p>
      </header>
      <dl>
        <div><dt>Student</dt><dd>{m.name}</dd></div><div><dt>Marksheet no.</dt><dd>{m.number}</dd></div>
        <div><dt>Father or guardian</dt><dd>{m.guardianName || '—'}</dd></div><div><dt>Class and section</dt><dd>{`${d.className} ${d.section}`.trim()}</dd></div>
        <div><dt>Mother</dt><dd>{m.motherName || '—'}</dd></div><div><dt>Roll no.</dt><dd>{m.rollNo}</dd></div>
        <div><dt>Date of birth</dt><dd>{day(m.dateOfBirth)}</dd></div><div><dt>Admission no.</dt><dd>{m.admissionNo || '—'}</dd></div>
      </dl>
      <table>
        <thead><tr><th>Subject</th>{full ? <><th className="num">Semester 1</th><th className="num">Semester 2</th></> : split && <><th className="num">Internal</th><th className="num">Exam</th></>}<th className="num">Total</th><th className="num">Out of</th><th className="num">%</th><th className="num">Grade</th></tr></thead>
        <tbody>
          {o.lines.map((l) => (
            <tr key={l.subject}><td>{l.subject}</td>
              {full ? <><td className="num">{n(l.sem1)}</td><td className="num">{n(l.sem2)}</td></> : split && <><td className="num">{l.internalMax > 0 ? n(l.internal) : '—'}</td><td className="num">{l.absent ? 'AB' : n(l.exam)}</td></>}
              <td className="num">{l.missing ? '—' : l.absent && !split ? 'AB' : l.total}</td><td className="num">{l.max}</td><td className="num">{l.missing ? '—' : l.percent}</td><td className="num">{l.grade || '—'}</td></tr>
          ))}
        </tbody>
        <tfoot><tr><th colSpan={full || split ? 3 : 1}>Grand total</th><th className="num">{o.total}</th><th className="num">{o.max}</th><th className="num">{o.result === 'INCOMPLETE' ? '—' : o.percent}</th><th className="num">{o.grade || '—'}</th></tr></tfoot>
      </table>
      <div className="outcome">
        <div><span>Result</span><strong>{RESULT[o.result]}</strong></div>
        <div><span>Percentage</span><strong>{o.result === 'INCOMPLETE' ? '—' : `${o.percent}%`}</strong></div>
        <div><span>Rank</span><strong>{m.rank ? `${m.rank} of ${d.classSize}` : '—'}</strong></div>
        <div><span>Attendance</span><strong>{m.workingDays ? `${m.present} of ${m.workingDays} days` : '—'}</strong></div>
      </div>
      {o.failedSubjects.length > 0 && <p>{o.result === 'COMPARTMENT' ? 'Compartment in' : 'Below pass mark in'}: {o.failedSubjects.join(', ')}</p>}
      {!full && <p className="remark"><b>Class teacher’s remark:</b> {m.remark || ''}</p>}
      <footer>
        <div className="signs"><span>Class teacher</span><span>Parent or guardian</span><span>Principal</span></div>
        <p>Pass mark {d.passPercent}% in each subject. Grades by %: {SCALE}.{!full && ' AB means absent.'}{d.publishedOn && ` Published ${day(d.publishedOn)}.`}</p>
      </footer>
    </article>
  );
}

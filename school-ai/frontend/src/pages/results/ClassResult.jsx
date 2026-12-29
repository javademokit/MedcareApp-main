import { useCallback, useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import api, { errorText } from '../../api.js';
import useLive from '../../live.js';
import { RESULT_PILL, RESULT_TEXT, semesterName } from '../../terms.jsx';

// A leading = + - or @ would run as a formula in Excel, so it gets a quote mark in front.
const csvCell = (v) => { const t = String(v ?? ''); return `"${(/^[=+\-@\t]/.test(t) ? `'${t}` : t).replaceAll('"', '""')}"`; };

export default function ClassResult({ section }) {
  const { year, semester, className } = section;
  const [data, setData] = useState(null);
  const [error, setError] = useState('');
  const [msg, setMsg] = useState('');
  const [busy, setBusy] = useState(false);
  const [remark, setRemark] = useState(null);
  const [reopening, setReopening] = useState(false);
  const [reason, setReason] = useState('');

  const load = useCallback(() => api.get('/results', { params: section }).then((r) => { setData(r.data); }).catch((e) => setError(errorText(e))),
    [year, semester, className, section.section]); // eslint-disable-line
  useEffect(() => { load(); }, [load]);
  useLive((c) => { if (c.type === 'settings' || (c.year === year && (semester === 0 || c.semester === semester))) load(); });

  const run = async (work, done) => {
    setError(''); setMsg(''); setBusy(true);
    try { const r = await work(); await load(); setMsg(done(r.data)); return true; }
    catch (e) { setError(errorText(e)); return false; } finally { setBusy(false); }
  };
  const publish = () => {
    if (!window.confirm('Publish this result? Marks, subjects and registration for this class will be locked.')) return;
    run(() => api.post('/results/publish', section), (d) => `Published for ${d.students} students.`);
  };
  const reopen = async () => {
    if (await run(() => api.post('/results/reopen', { ...section, reason }), () => 'Result reopened. Marks can be changed.')) { setReopening(false); setReason(''); }
  };
  const draft = async (r) => {
    setRemark({ ...r, text: '', loading: true });
    try {
      const { data: d } = await api.post('/results/remark-draft', { year, semester, studentId: r.studentId });
      setRemark({ ...r, text: d.remark, facts: d.facts, source: d.source });
    } catch (e) { setRemark({ ...r, text: r.remark || '', error: errorText(e) }); }
  };
  const saveRemark = async () => {
    try { await api.put('/results/remark', { year, semester, studentId: remark.studentId, remark: remark.text }); setRemark(null); setMsg('Remark saved.'); load(); }
    catch (e) { setRemark({ ...remark, error: errorText(e) }); }
  };

  if (!data) return <section className="card">{error ? <p className="error">{error}</p> : <p className="muted">Loading…</p>}</section>;

  const { summary, rows } = data;
  const subjects = [...new Set(rows.flatMap((r) => r.outcome.lines.map((l) => l.subject)))];
  const label = `${className} ${section.section}`.trim();
  const sheetLink = `/marksheets?${new URLSearchParams({ year, semester, class: className, section: section.section })}`;

  const download = () => {
    const head = ['Roll no.', 'Adm. no.', 'Name', ...subjects, 'Total', 'Out of', 'Percent', 'Grade', 'Result', 'Rank'];
    const body = rows.map((r) => [r.rollNo, r.admissionNo, r.name,
      ...subjects.map((s) => { const l = r.outcome.lines.find((x) => x.subject === s); return !l || l.missing ? '' : l.absent ? 'AB' : l.total; }),
      r.outcome.total, r.outcome.max, r.outcome.percent, r.outcome.grade, RESULT_TEXT[r.outcome.result], r.rank]);
    const url = URL.createObjectURL(new Blob([`\ufeff${[head, ...body].map((x) => x.map(csvCell).join(',')).join('\r\n')}`], { type: 'text/csv' }));
    const a = document.createElement('a');
    a.href = url; a.download = `Result ${label} ${semesterName(semester)} ${year}.csv`; a.click();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
  };

  return (
    <>
      <div className="kpis">
        <div className="kpi"><small>Registered</small><strong>{summary.registered}</strong><span>{summary.incomplete ? `${summary.incomplete} with marks missing` : 'All marks entered'}</span></div>
        <div className="kpi"><small>Passed</small><strong>{summary.passRate == null ? '—' : `${summary.passRate}%`}</strong><span>{summary.pass} pass, {summary.compartment} compartment, {summary.fail} fail</span></div>
        <div className="kpi"><small>Class average</small><strong>{summary.average == null ? '—' : `${summary.average}%`}</strong><span>Students with all marks</span></div>
        <div className="kpi"><small>First rank</small><strong className="name">{summary.topper || '—'}</strong></div>
      </div>
      <section className="card">
        <div className="row between">
          <h2>Class {label}, {semesterName(semester).toLowerCase()}, {year} {data.published ? <span className="pill ok">Published {data.publishedOn}</span> : <span className="pill warn">{semester === 0 ? 'Provisional' : 'Not published'}</span>}</h2>
          {rows.length > 0 && <div className="row"><button className="btn ghost sm" onClick={download}>Download CSV</button><Link className="btn ghost sm" to={sheetLink}>All marksheets</Link></div>}
        </div>
        {data.notReady && <p className="note">{data.notReady}</p>}
        <div className="scroll">
          <table className="grid result">
            <thead><tr><th>Roll</th><th className="stick">Name</th>{subjects.map((s) => <th key={s} className="num">{s}</th>)}<th className="num">Total</th><th className="num">%</th><th>Grade</th><th>Result</th><th className="num">Rank</th><th /></tr></thead>
            <tbody>
              {rows.map((r) => {
                const o = r.outcome;
                return (
                  <tr key={r.studentId}><td>{r.rollNo}</td><td className="stick">{r.name}</td>
                    {subjects.map((s) => {
                      const l = o.lines.find((x) => x.subject === s);
                      return <td key={s} className={`num${l && !l.missing && !l.pass ? ' low' : ''}`}>{!l || l.missing ? '—' : l.absent ? 'AB' : l.total}</td>;
                    })}
                    <td className="num">{o.total}/{o.max}</td><td className="num">{o.result === 'INCOMPLETE' ? '—' : o.percent}</td><td>{o.grade || '—'}</td>
                    <td><span className={`pill flush ${RESULT_PILL[o.result]}`}>{RESULT_TEXT[o.result]}</span></td><td className="num">{r.rank ?? '—'}</td>
                    <td className="nowrap"><Link to={`/marksheets?${new URLSearchParams({ year, semester, student: r.studentId })}`}>Marksheet</Link>
                      {semester !== 0 && !data.published && <> <button className="link" onClick={() => setRemark({ ...r, text: r.remark || '' })}>{r.remark ? 'Edit remark' : 'Remark'}</button></>}</td>
                  </tr>
                );
              })}
              {rows.length === 0 && <tr><td colSpan="8" className="muted">No one is registered in this class for this term. <Link to="/registration">Go to Registration</Link></td></tr>}
            </tbody>
          </table>
        </div>
        <div className="row">
          {semester !== 0 && !data.published && <button className="btn" onClick={publish} disabled={busy || !rows.length}>Publish result</button>}
          {semester !== 0 && data.published && !reopening && <button className="btn ghost" onClick={() => setReopening(true)}>Reopen result</button>}
          {reopening && data.published && <><label className="inline">Reason<input autoFocus value={reason} maxLength="200" onChange={(e) => setReason(e.target.value)} placeholder="Maths marks rechecked" /></label><button className="btn" onClick={reopen} disabled={busy || !reason.trim()}>Reopen</button><button className="link" onClick={() => setReopening(false)}>Cancel</button></>}
          {msg && <span className="ok-text" role="status">{msg}</span>}{error && <span className="error" role="alert">{error}</span>}
        </div>
        {data.history?.length > 0 && <details><summary>Publish history</summary><ul className="history">{data.history.map((h, i) => <li key={i}>{h.action} on {h.at.replace('T', ' at ')}{h.reason ? `: ${h.reason}` : ''}</li>)}</ul></details>}
      </section>

      {remark && (
        <section className="card">
          <h2>Marksheet remark for {remark.name}</h2>
          <textarea rows="3" maxLength="400" value={remark.loading ? 'Writing…' : remark.text} disabled={remark.loading} aria-label="Remark" onChange={(e) => setRemark({ ...remark, text: e.target.value })} />
          {remark.facts && <p className="muted">Based on: {remark.facts}{remark.source === 'template' ? ' Written from a template. Add an OpenAI key for AI wording.' : ''} Read and edit it before saving.</p>}
          <div className="row"><button className="btn" onClick={saveRemark} disabled={remark.loading}>Save remark</button><button className="btn ghost" onClick={() => draft(remark)} disabled={remark.loading}>Draft with AI</button><button className="link" onClick={() => setRemark(null)}>Cancel</button>{remark.error && <span className="error" role="alert">{remark.error}</span>}</div>
        </section>
      )}
      {semester === 0 && data.published && rows.length > 0 && <Promote section={section} rows={rows} />}
    </>
  );
}

function Promote({ section, rows }) {
  const { year, className } = section;
  const start = Number(year.slice(0, 4)) + 1;
  const nextYear = `${start}-${String((start + 1) % 100).padStart(2, '0')}`;
  const [to, setTo] = useState(/^\d+$/.test(className) ? String(Number(className) + 1) : '');
  const [toSection, setToSection] = useState(section.section);
  const [ticked, setTicked] = useState(() => Object.fromEntries(rows.map((r) => [r.studentId, r.outcome.result === 'PASS'])));
  const [error, setError] = useState('');
  const [msg, setMsg] = useState('');
  const [busy, setBusy] = useState(false);
  const ids = rows.filter((r) => ticked[r.studentId]).map((r) => r.studentId);

  const go = async () => {
    if (!window.confirm(`Move ${ids.length} students to class ${to} ${toSection} and register them for ${nextYear}?`)) return;
    setError(''); setMsg(''); setBusy(true);
    try {
      const { data: d } = await api.post('/results/promote', { year, className, section: section.section, studentIds: ids, toClassName: to, toSection });
      setMsg(`Promoted ${d.promoted} students to ${d.year}.${d.skipped ? ` ${d.skipped} were already registered for ${d.year}.` : ''}`);
    } catch (e) { setError(errorText(e)); } finally { setBusy(false); }
  };

  return (
    <section className="card">
      <h2>Promote to {nextYear}</h2>
      <p className="muted">Students who passed are ticked. Students you leave out stay in class {className}, and you can register them there for {nextYear}.</p>
      <div className="ticks">{rows.map((r) => <label key={r.studentId} className="inline"><input type="checkbox" checked={!!ticked[r.studentId]} onChange={(e) => setTicked({ ...ticked, [r.studentId]: e.target.checked })} />{r.name}{r.outcome.result !== 'PASS' && <span className={`pill ${RESULT_PILL[r.outcome.result]}`}>{RESULT_TEXT[r.outcome.result]}</span>}</label>)}</div>
      <div className="row">
        <label className="inline">To class<input value={to} onChange={(e) => setTo(e.target.value)} style={{ width: 80 }} /></label>
        <label className="inline">Section<input value={toSection} onChange={(e) => setToSection(e.target.value)} style={{ width: 80 }} /></label>
        <button className="btn" onClick={go} disabled={busy || !to.trim() || !ids.length}>Promote {ids.length} students</button>
        {msg && <span className="ok-text" role="status">{msg}</span>}{error && <span className="error" role="alert">{error}</span>}
      </div>
    </section>
  );
}

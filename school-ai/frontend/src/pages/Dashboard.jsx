import { useCallback, useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import api, { errorText } from '../api.js';

const rupees = (n) => `₹${Number(n || 0).toLocaleString('en-IN')}`;
const dayLabel = (d) => new Date(`${d}T00:00:00`).toLocaleDateString('en-IN', { weekday: 'short' });

export default function Dashboard() {
  const [data, setData] = useState(null);
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);

  const load = useCallback(() => {
    api.get('/dashboard').then((r) => { setData(r.data); setError(''); }).catch((e) => setError(errorText(e)));
  }, []);
  useEffect(load, [load]);

  const addDemo = async () => {
    setBusy(true);
    try { await api.post('/demo/seed'); load(); } catch (e) { setError(errorText(e)); } finally { setBusy(false); }
  };

  if (error) return <div className="page"><h1>Dashboard</h1><p className="error">{error}</p></div>;
  if (!data) return <div className="page"><h1>Dashboard</h1><p>Loading…</p></div>;

  const empty = data.students === 0;
  return (
    <div className="page">
      <div className="page-head">
        <div><h1>Dashboard</h1><p className="muted">Attendance, fees, results and alerts for the whole school.</p></div>
        <button className="btn ghost" onClick={load}>Refresh</button>
      </div>

      {empty && (
        <div className="card callout">
          <strong>No students yet.</strong>
          <p>Add students on the Students page, or fill the school with made-up sample students to see how the dashboard looks.</p>
          <div className="row">
            <Link className="btn" to="/students">Add students</Link>
            <button className="btn ghost" onClick={addDemo} disabled={busy}>{busy ? 'Adding…' : 'Add sample students'}</button>
          </div>
        </div>
      )}

      <div className="kpis">
        <div className="kpi"><small>Students</small><strong>{data.students}</strong></div>
        <div className="kpi"><small>Present today</small><strong>{data.presentTodayMarked ? `${data.presentToday}%` : '—'}</strong><span>{data.presentTodayMarked ? `${data.presentTodayMarked} marked` : 'Not marked yet'}</span></div>
        <div className="kpi"><small>Fees collected this month</small><strong>{rupees(data.feesCollectedThisMonth)}</strong><span>{rupees(data.feesOutstanding)} still due</span></div>
        <div className="kpi alert"><small>AI alerts</small><strong>{data.alerts}</strong><span>For staff to review</span></div>
      </div>

      <div className="grid2">
        <section className="card">
          <h2>Attendance, last 7 days</h2>
          <div className="bars" role="img" aria-label="Attendance percent for the last 7 days">
            {data.attendanceTrend.map((d) => (
              <div className="bar-col" key={d.date}>
                <span className="bar-val">{d.marked ? `${Math.round(d.percent)}%` : ''}</span>
                <span className="bar" style={{ height: `${d.marked ? d.percent : 2}%` }} />
                <small>{dayLabel(d.date)}</small>
              </div>
            ))}
          </div>
        </section>
        <section className="card">
          <h2>AI insights</h2>
          {data.insights.length === 0 && <p className="muted">No alerts. Alerts appear when attendance or marks fall, or fees run late.</p>}
          <ul className="insights">
            {data.insights.map((i, idx) => (
              <li key={idx} className={`ins ${i.kind}`}>
                <strong>{i.student}</strong> <small>{i.class}</small>
                <span>{i.text}</span>
              </li>
            ))}
          </ul>
        </section>
      </div>

      <section className="card">
        <h2>Classes</h2>
        <table>
          <thead><tr><th>Class</th><th className="num">Students</th><th className="num">Attendance (30 days)</th><th className="num">Average marks</th><th>Status</th></tr></thead>
          <tbody>
            {data.classes.map((c) => (
              <tr key={c.class}>
                <td>{c.class}</td><td className="num">{c.students}</td>
                <td className="num">{c.attendance == null ? '—' : `${c.attendance}%`}</td>
                <td className="num">{c.marks == null ? '—' : `${c.marks}%`}</td>
                <td><span className={`pill ${c.status === 'On track' ? 'ok' : 'warn'}`}>{c.status}</span></td>
              </tr>
            ))}
            {data.classes.length === 0 && <tr><td colSpan="5" className="muted">No classes yet.</td></tr>}
          </tbody>
        </table>
      </section>
    </div>
  );
}

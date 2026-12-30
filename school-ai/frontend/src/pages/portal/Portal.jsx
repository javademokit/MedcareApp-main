import { useCallback, useEffect, useState } from 'react';
import { Link, NavLink, Route, Routes, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import api, { errorText } from '../../api.js';
import Printed from '../../Printed.jsx';
import LoginPage from '../LoginPage.jsx';
import { attempt } from '../../money.jsx';
import { RESULT_PILL, RESULT_TEXT, semesterName } from '../../terms.jsx';
import { Sheet } from '../Marksheets.jsx';
import { Copy } from '../Receipt.jsx';
import PortalFees from './PortalFees.jsx';

/** The student side: own marksheets and own fees. It uses only /api/portal, which needs the student's sign-in. */
export default function Portal() {
  const [me, setMe] = useState(undefined);
  const [error, setError] = useState('');
  const load = useCallback(() => api.get('/portal/me').then((r) => { setMe(r.data); setError(''); }).catch((e) => { if (e?.response?.status === 401) setMe(null); else setError(errorText(e)); }), []);
  useEffect(() => { load(); }, [load]);
  // When the session ends, any request brings the sign-in page back.
  useEffect(() => {
    const id = api.interceptors.response.use((r) => r, (e) => { if (e?.response?.status === 401) setMe(null); return Promise.reject(e); });
    return () => api.interceptors.response.eject(id);
  }, []);
  const leave = () => api.post('/portal/logout').then(() => setMe(null)).catch((e) => setError(errorText(e)));

  if (me === undefined) return <main className="portal-main">{error ? <p className="error" role="alert">{error}</p> : <p className="muted">Loading…</p>}</main>;
  if (me === null) return <Login onDone={load} />;
  const tab = ({ isActive }) => `nav-link${isActive ? ' is-active' : ''}`;
  return (
    <>
      <header className="portal-head no-print">
        <div><strong>{me.schoolName}</strong><small>{me.name}, class {me.className}, admission no. {me.admissionNo}</small></div>
        <nav><NavLink className={tab} to="/portal" end>Marksheets</NavLink><NavLink className={tab} to="/portal/fees">Fees</NavLink></nav>
        <button className="btn ghost sm" onClick={leave}>Sign out</button>
      </header>
      <main className="portal-main">
        {error && <p className="error" role="alert">{error}</p>}
        <Routes>
          <Route path="/portal" element={<Results />} />
          <Route path="/portal/marksheet" element={<Marksheet />} />
          <Route path="/portal/fees" element={<PortalFees />} />
          <Route path="/portal/receipts/:id" element={<PortalReceipt />} />
          <Route path="*" element={<p>Page not found. <Link to="/portal">Go to marksheets</Link></p>} />
        </Routes>
      </main>
    </>
  );
}

function Login({ onDone }) {
  const [f, setF] = useState({ admissionNo: '', pin: '' });
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  const go = useNavigate();
  const submit = (e) => {
    e.preventDefault();
    attempt({ setBusy, setError, setMsg: () => {} }, async () => { await api.post('/portal/login', f); go('/portal', { replace: true }); await onDone(); }, errorText);
  };
  return (
    <LoginPage>
      <form className="card" onSubmit={submit}>
        <h1>Student sign in</h1>
        <p className="muted">See and download your marksheets, and pay school fees.</p>
        <label>Admission number<input value={f.admissionNo} onChange={(e) => setF({ ...f, admissionNo: e.target.value })} autoComplete="username" required /></label>
        <label>PIN<input type="password" inputMode="numeric" value={f.pin} onChange={(e) => setF({ ...f, pin: e.target.value })} autoComplete="current-password" required /></label>
        {error && <p className="error" role="alert">{error}</p>}
        <button className="btn" disabled={busy}>{busy ? 'Signing in…' : 'Sign in'}</button>
        <p className="muted">No PIN, or forgot it? Ask the school office for a new one.</p>
        <p className="muted">School staff? <Link to="/">Go to admin sign in</Link></p>
      </form>
    </LoginPage>
  );
}

function Results() {
  const [rows, setRows] = useState(null);
  const [error, setError] = useState('');
  useEffect(() => { api.get('/portal/results').then((r) => setRows(r.data)).catch((e) => setError(errorText(e))); }, []);
  const link = (r, semester) => `/portal/marksheet?${new URLSearchParams({ year: r.year, semester })}`;
  return (
    <div className="page">
      <h1>Marksheets</h1>
      <section className="card">
        {error && <p className="error" role="alert">{error}</p>}
        {!rows && !error && <p className="muted">Loading…</p>}
        {rows?.length === 0 && <p className="muted">No results are published yet. Your marksheet appears here when the school publishes it.</p>}
        {rows?.length > 0 && <table>
          <thead><tr><th>Term</th><th>Class</th><th className="num">%</th><th>Result</th><th>Marksheet</th></tr></thead>
          <tbody>{rows.map((r) => (
            <tr key={`${r.year}${r.semester}`}><td>{semesterName(r.semester)}<br /><small className="muted">{r.year}</small></td><td>{r.className} {r.section}</td><td className="num">{r.percent ?? '—'}</td>
              <td><span className={`pill flush ${RESULT_PILL[r.result]}`}>{RESULT_TEXT[r.result]}</span></td>
              <td><Link to={link(r, r.semester)}>{semesterName(r.semester)}</Link>{r.fullYear && <><br /><Link to={link(r, 0)}>Full year</Link></>}</td></tr>))}</tbody>
        </table>}
      </section>
    </div>
  );
}

function useLoad(url, params) {
  const [data, setData] = useState(null);
  const [error, setError] = useState('');
  const key = JSON.stringify(params);
  useEffect(() => { api.get(url, { params: JSON.parse(key) }).then((r) => setData(r.data)).catch((e) => setError(errorText(e))); }, [url, key]);
  return { data, error };
}

function Marksheet() {
  const [params] = useSearchParams();
  const { data: d, error } = useLoad('/portal/marksheet', { year: params.get('year') || '', semester: params.get('semester') || 0 });
  if (!d) return <div className="page"><h1>Marksheet</h1>{error ? <p className="error" role="alert">{error}</p> : <p className="muted">Loading…</p>}<Link to="/portal">Back to marksheets</Link></div>;
  const m = d.marksheets[0];
  return <Printed back="/portal" backText="Back to marksheets" selector=".sheet" name={`Marksheet ${m.name} ${semesterName(d.semester)} ${d.year}`}><Sheet m={m} d={d} /></Printed>;
}

function PortalReceipt() {
  const { id } = useParams();
  const { data: d, error } = useLoad(`/portal/receipts/${id}`, {});
  if (!d) return <div className="page"><h1>Receipt</h1>{error ? <p className="error" role="alert">{error}</p> : <p className="muted">Loading…</p>}<Link to="/portal/fees">Back to fees</Link></div>;
  return <Printed back="/portal/fees" backText="Back to fees" selector=".receipt" name={`Receipt ${d.payment.receiptNo} ${d.payment.payerName}`}><div className="receipts"><Copy d={d} label="Parent copy" /></div></Printed>;
}

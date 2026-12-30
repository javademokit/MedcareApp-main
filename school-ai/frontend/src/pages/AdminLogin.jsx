import { useState } from 'react';
import { Link } from 'react-router-dom';
import api, { errorText } from '../api.js';
import LoginPage from './LoginPage.jsx';
import { attempt } from '../money.jsx';

/** Sign-in for school staff. The first time, it asks for a new user name and password instead. */
export default function AdminLogin({ setUp, onDone }) {
  const [f, setF] = useState({ username: '', password: '', again: '' });
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  const set = (k) => (e) => setF({ ...f, [k]: e.target.value });
  const submit = (e) => {
    e.preventDefault();
    if (!setUp && f.password !== f.again) { setError('The two passwords are not the same.'); return; }
    attempt({ setBusy, setError, setMsg: () => {} }, async () => { await api.post(setUp ? '/admin/login' : '/admin/setup', { username: f.username, password: f.password }); await onDone(); }, errorText);
  };
  return (
    <LoginPage>
      <form className="card" onSubmit={submit}>
        <h1>{setUp ? 'School admin sign in' : 'Set up the school admin login'}</h1>
        {!setUp && <p className="muted">Choose the user name and password for the school office. Keep them safe.</p>}
        <label>User name<input value={f.username} onChange={set('username')} autoComplete="username" required /></label>
        <label>Password<input type="password" value={f.password} onChange={set('password')} autoComplete={setUp ? 'current-password' : 'new-password'} minLength={setUp ? undefined : 10} required /></label>
        {!setUp && <label>Password again<input type="password" value={f.again} onChange={set('again')} autoComplete="new-password" required /></label>}
        {error && <p className="error" role="alert">{error}</p>}
        <button className="btn" disabled={busy}>{busy ? 'Please wait…' : setUp ? 'Sign in' : 'Create admin login'}</button>
        <p className="muted">Are you a student? <Link to="/portal">Go to student sign in</Link></p>
      </form>
    </LoginPage>
  );
}

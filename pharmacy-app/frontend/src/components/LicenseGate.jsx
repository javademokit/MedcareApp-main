import { useEffect, useState } from 'react';
import api from '../api';

/**
 * Locks the whole app when the licence has expired: no login, no menu, no scrolling, nothing to click.
 * The server also refuses every API call, so this screen is not the only guard.
 */
export default function LicenseGate({ children }) {
  const [status, setStatus] = useState(null);

  useEffect(() => {
    let live = true;
    const check = () => api.get('/license/status').then((r) => { if (live) setStatus(r.data); }).catch(() => {});
    check();
    const timer = setInterval(check, 15 * 1000);
    const onExpired = () => setStatus((s) => ({ ...(s || {}), expired: true }));
    window.addEventListener('license-expired', onExpired);
    return () => { live = false; clearInterval(timer); window.removeEventListener('license-expired', onExpired); };
  }, []);

  useEffect(() => {
    if (!status?.expired) return undefined;
    const prevent = (e) => e.preventDefault();
    const prevOverflow = document.body.style.overflow;
    document.body.style.overflow = 'hidden';
    document.addEventListener('wheel', prevent, { passive: false });
    document.addEventListener('touchmove', prevent, { passive: false });
    document.addEventListener('keydown', prevent);
    document.addEventListener('contextmenu', prevent);
    return () => {
      document.body.style.overflow = prevOverflow;
      document.removeEventListener('wheel', prevent);
      document.removeEventListener('touchmove', prevent);
      document.removeEventListener('keydown', prevent);
      document.removeEventListener('contextmenu', prevent);
    };
  }, [status?.expired]);

  if (!status?.expired) return children;

  const on = status.expiresAt ? new Date(status.expiresAt).toLocaleString('en-IN', { day: '2-digit', month: 'long', year: 'numeric', hour: '2-digit', minute: '2-digit' }) : '';
  return (
    <div role="alertdialog" aria-modal="true" aria-label="Licence expired" tabIndex={-1}
      style={{ position: 'fixed', inset: 0, zIndex: 2147483647, background: 'linear-gradient(160deg, #0d2b22, #14463a)', color: '#fff', display: 'grid', placeItems: 'center', padding: 24, textAlign: 'center', userSelect: 'none' }}>
      <div style={{ maxWidth: 520, display: 'grid', gap: 14 }}>
        <div style={{ fontSize: 54 }} aria-hidden="true">🔒</div>
        <h1 style={{ margin: 0, fontSize: 30, color: '#fff', position: 'static', clip: 'auto', width: 'auto', height: 'auto' }}>Your software licence has expired</h1>
        {on && <p style={{ margin: 0, opacity: 0.85 }}>It ended on {on}. The software is locked until the licence is renewed.</p>}
        <p style={{ margin: 0, opacity: 0.85 }}>Please contact the Zavetra Tech &amp; AI administrator to renew your licence.</p>
        <p style={{ margin: 0, fontWeight: 700 }}>9742446492 · 8095042235<br />zavetratech@gmail.com</p>
      </div>
    </div>
  );
}

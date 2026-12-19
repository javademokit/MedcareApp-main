import { useCallback, useEffect, useRef, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { ClipboardCheck } from 'lucide-react';
import api from '../api';
import { dateTime } from '../fmt';

/** Header icon: lists audits that finished or failed and that this user has not opened yet. */
export default function AuditBell() {
  const [rows, setRows] = useState([]);
  const [open, setOpen] = useState(false);
  const box = useRef(null);
  const nav = useNavigate();
  const roles = JSON.parse(localStorage.getItem('user') || 'null')?.roles || [];
  const allowed = roles.some((r) => ['ADMIN', 'MANAGER', 'AUDITOR'].includes(r));

  const load = useCallback(() => {
    if (!allowed) return;
    api.get('/audit-runs/notifications').then((r) => setRows(r.data || [])).catch(() => {});
  }, [allowed]);
  useEffect(() => { load(); const t = setInterval(load, 30000); return () => clearInterval(t); }, [load]);
  useEffect(() => {
    if (!open) return undefined;
    const close = (e) => { if (box.current && !box.current.contains(e.target)) setOpen(false); };
    document.addEventListener('mousedown', close);
    return () => document.removeEventListener('mousedown', close);
  }, [open]);
  if (!allowed) return null;
  const critical = rows.some((r) => r.status === 'FAILED' || (r.summary?.high || 0) > 0);

  return (
    <div className="xb" ref={box}>
      <button type="button" className={`xb-btn${critical ? ' has-urgent' : ''}`} aria-label={`Audit notifications: ${rows.length}`} onClick={() => setOpen((o) => !o)}>
        <ClipboardCheck size={18} />{rows.length > 0 && <span className="xb-count">{rows.length}</span>}
      </button>
      {open && (
        <div className="xb-panel" role="dialog" aria-label="Audit notifications">
          <div className="xb-head"><strong>Audit results</strong><span>{rows.length ? `${rows.length} new` : 'All clear'}</span></div>
          <div className="xb-list">
            {rows.length === 0 && <p className="xb-empty">No new audit results.</p>}
            <ul>
              {rows.map((r) => (
                <li key={r.id} className="xb-item" style={{ cursor: 'pointer' }} onClick={() => { setOpen(false); nav(`/audit/${r.id}`); }}>
                  <div><b>{r.runNo} {r.status === 'FAILED' ? 'failed' : 'is ready'}</b>
                    <small>{r.status === 'FAILED' ? r.error : `${r.summary?.high ?? 0} high, ${r.summary?.medium ?? 0} medium, ${r.summary?.low ?? 0} low`}</small></div>
                  <div className="xb-when"><small>{dateTime(r.completedAt || r.createdAt)}</small></div>
                </li>
              ))}
            </ul>
          </div>
        </div>
      )}
    </div>
  );
}

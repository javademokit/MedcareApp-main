import { useCallback, useEffect, useRef, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { Bell } from 'lucide-react';
import api from '../api';

const DAY = 86400000;
const fmtDate = (value) => new Date(`${value}T00:00:00`).toLocaleDateString('en-IN', { day: '2-digit', month: 'short', year: 'numeric' });

function daysLeft(value) {
  const today = new Date();
  today.setHours(0, 0, 0, 0);
  return Math.round((new Date(`${value}T00:00:00`) - today) / DAY);
}

/** Bell in the top bar: shows how many batches are expired or expiring within 90 days; click for the list. */
export default function ExpiryBell() {
  const [rows, setRows] = useState([]);
  const [open, setOpen] = useState(false);
  const [failed, setFailed] = useState(false);
  const box = useRef(null);
  const navigate = useNavigate();

  const load = useCallback(() => {
    api.get('/inventory/expiring', { params: { days: 90 } })
      .then((r) => { setRows(r.data || []); setFailed(false); })
      .catch(() => setFailed(true));
  }, []);

  useEffect(() => {
    load();
    const timer = setInterval(load, 5 * 60 * 1000);
    return () => clearInterval(timer);
  }, [load]);

  useEffect(() => {
    if (!open) return undefined;
    const close = (event) => { if (box.current && !box.current.contains(event.target)) setOpen(false); };
    const esc = (event) => { if (event.key === 'Escape') setOpen(false); };
    document.addEventListener('mousedown', close);
    document.addEventListener('keydown', esc);
    return () => { document.removeEventListener('mousedown', close); document.removeEventListener('keydown', esc); };
  }, [open]);

  const items = rows
    .filter((b) => b.status !== 'RECALLED')
    .map((b) => ({ ...b, left: daysLeft(b.expiryDate) }))
    .sort((a, b) => a.left - b.left);
  const expired = items.filter((b) => b.left < 0);
  const soon = items.filter((b) => b.left >= 0 && b.left <= 30);
  const later = items.filter((b) => b.left > 30);
  const groups = [
    ['Expired', 'bad', expired],
    ['Expiring within 30 days', 'warn', soon],
    ['Expiring in 31 to 90 days', 'ok', later],
  ].filter(([, , list]) => list.length);
  const urgent = expired.length + soon.length;

  return (
    <div className="xb" ref={box}>
      <button type="button" className={`xb-btn${urgent ? ' has-urgent' : ''}`} aria-label={`Expiry alerts: ${items.length} batches`}
        aria-expanded={open} onClick={() => { setOpen((v) => !v); if (!open) load(); }}>
        <Bell size={19} aria-hidden="true" />
        {items.length > 0 && <span className={`xb-count${expired.length ? ' bad' : ''}`}>{items.length > 99 ? '99+' : items.length}</span>}
      </button>
      {open && (
        <div className="xb-panel" role="dialog" aria-label="Medicines expiring soon">
          <div className="xb-head">
            <strong>Expiry alerts</strong>
            <span>{items.length ? `${expired.length} expired, ${soon.length} within 30 days` : 'All clear'}</span>
          </div>
          <div className="xb-list">
            {failed && <p className="xb-empty">Could not load expiry alerts. Try again in a moment.</p>}
            {!failed && !items.length && <p className="xb-empty">No medicines are expired or expiring in the next 90 days.</p>}
            {groups.map(([label, tone, list]) => (
              <section key={label}>
                <h4 className={`xb-group ${tone}`}>{label} <span>{list.length}</span></h4>
                <ul>
                  {list.map((b) => (
                    <li key={b.id} className="xb-item">
                      <div>
                        <b>{b.medicineName}</b>
                        <small>Batch {b.batchNo} · {b.qtyAvailable} units left</small>
                      </div>
                      <div className={`xb-when ${tone}`}>
                        <b>{fmtDate(b.expiryDate)}</b>
                        <small>{b.left < 0 ? `${Math.abs(b.left)} day${Math.abs(b.left) === 1 ? '' : 's'} ago` : b.left === 0 ? 'Today' : `in ${b.left} day${b.left === 1 ? '' : 's'}`}</small>
                      </div>
                    </li>
                  ))}
                </ul>
              </section>
            ))}
          </div>
          <div className="xb-foot">
            <button type="button" className="btn ghost sm" onClick={() => { setOpen(false); navigate('/inventory'); }}>Open Stock and expiry</button>
          </div>
        </div>
      )}
    </div>
  );
}

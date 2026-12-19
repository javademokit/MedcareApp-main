import { useCallback, useEffect, useState } from 'react';
import { MessageSquare } from 'lucide-react';
import api from '../api';

/** Top-bar icon that shows only how many bill SMS were sent today. Hidden if the count cannot be loaded. */
export default function SmsBell() {
  const [today, setToday] = useState(null);

  const load = useCallback(() => {
    api.get('/dashboard/sms', { params: { days: 1 } })
      .then((r) => { const d = r.data || []; setToday(d[d.length - 1] || { sent: 0, failed: 0 }); })
      .catch(() => setToday(null));
  }, []);

  useEffect(() => {
    load();
    const timer = setInterval(load, 2 * 60 * 1000);
    return () => clearInterval(timer);
  }, [load]);

  if (!today) return null;
  const label = `SMS sent today: ${today.sent}${today.failed ? `, ${today.failed} not delivered` : ''}`;
  return (
    <div className="xb">
      <span className={`xb-btn${today.failed ? ' has-urgent' : ''}`} role="img" aria-label={label} title={label}>
        <MessageSquare size={19} aria-hidden="true" />
        <span className={`xb-count${today.failed ? ' bad' : ''}`}>{today.sent > 99 ? '99+' : today.sent}</span>
      </span>
    </div>
  );
}

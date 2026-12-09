import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import api from '../api';
import { useAuth } from '../auth';

export default function SiteHeader() {
  const [now, setNow] = useState(() => new Date());
  const { user } = useAuth();
  const [branchName, setBranchName] = useState('');

  useEffect(() => {
    const timer = window.setInterval(() => setNow(new Date()), 1000);
    return () => window.clearInterval(timer);
  }, []);

  useEffect(() => {
    if (!user) {
      setBranchName('');
      return undefined;
    }

    if (!user.roles?.includes('ADMIN')) {
      setBranchName(user.branchName || '');
      return undefined;
    }

    let active = true;
    const selectedBranchId = localStorage.getItem('selectedBranchId') || user.branchId;
    api.get('/branches').then(({ data }) => {
      if (!active) return;
      const branch = data.find((entry) => entry.id === selectedBranchId)
        || data.find((entry) => entry.id === user.branchId)
        || data[0];
      setBranchName(branch?.branchName || '');
    }).catch(() => {
      if (active) setBranchName('');
    });

    return () => { active = false; };
  }, [user]);

  const dateLabel = new Intl.DateTimeFormat(undefined, {
    weekday: 'short',
    month: 'short',
    day: 'numeric',
    year: 'numeric',
  }).format(now);
  const timeLabel = new Intl.DateTimeFormat(undefined, {
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
    hourCycle: 'h23',
  }).format(now);

  return (
    <header className="site-header">
      <div className="site-header-inner">
        <div className="site-header-brand">
          <Link className="site-brand" to="/" aria-label="PharmaOne 360 home">
            <img src="/pharmaone-360.png" alt="" />
            <span>PharmaOne 360</span>
          </Link>
          {branchName && <span className="site-branch-label">Branch: {branchName}</span>}
        </div>
        <div className="site-header-status">
          <span className="site-care-status">
            <svg viewBox="0 0 24 24" aria-hidden="true">
              <path d="M4 13v-2a8 8 0 0 1 16 0v2" />
              <path d="M4 13h3v6H6a2 2 0 0 1-2-2v-4Zm16 0h-3v6h1a2 2 0 0 0 2-2v-4ZM9 20h4" />
            </svg>
            24/7 Care
          </span>
          <span className="site-date-time" aria-label={`Current local date and time: ${dateLabel}, ${timeLabel}`}>
            <time dateTime={now.toISOString()}>
              <strong className="site-date-label">{dateLabel}</strong>
              <strong className="site-digital-clock">{timeLabel}</strong>
            </time>
          </span>
        </div>
      </div>
    </header>
  );
}

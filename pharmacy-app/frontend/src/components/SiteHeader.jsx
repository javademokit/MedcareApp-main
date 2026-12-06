import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';

export default function SiteHeader() {
  const [now, setNow] = useState(() => new Date());

  useEffect(() => {
    const timer = window.setInterval(() => setNow(new Date()), 1000);
    return () => window.clearInterval(timer);
  }, []);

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
        <Link className="site-brand" to="/" aria-label="PharmaOne 360 home">
          <img src="/pharmaone-360.png" alt="" />
          <span>PharmaOne 360</span>
        </Link>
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

import { daysUntil, date } from '../fmt';

export function ExpiryChip({ value }) {
  if (!value) return null;
  const d = daysUntil(value);
  const cls = d <= 30 ? 'bad' : d <= 90 ? 'soon' : 'ok';
  const label = d < 0 ? `Expired ${date(value)}` : date(value);
  return <span className={`exp ${cls}`} title={d < 0 ? 'Expired' : `${d} days left`}>{label}</span>;
}

export const MissingExpiry = () => <span className="badge OPEN" title="Cannot be sold until the expiry is added in the supplier bill.">Not on bill</span>;

export const ScheduleBadge = ({ value }) => (
  <span className={`badge ${value}`}>{value === 'OTC' ? 'Available (OTC)' : `Sch. ${value}`}</span>
);

export function Modal({ title, onClose, wide, scrollable, centered, hideClose, children }) {
  return (
    <div className={`overlay${centered ? ' centered' : ''}`} onMouseDown={(e) => e.target === e.currentTarget && onClose()}>
      <div className={`modal ${wide ? 'wide' : ''} ${scrollable ? 'scrollable' : ''} ${centered ? 'compact' : ''}`}
        role="dialog" aria-modal="true" aria-label={title}>
        <div className="head">
          <h2 style={{ margin: 0 }}>{title}</h2>
          {!hideClose && <button className="btn ghost sm" onClick={onClose}>Close</button>}
        </div>
        {children}
      </div>
    </div>
  );
}

export const Field = ({ label, children, full }) => (
  <label className={`f ${full ? 'full' : ''}`}>
    {label}
    {children}
  </label>
);

export const Empty = ({ children }) => <div className="empty">{children}</div>;

import { useState } from 'react';
import api, { errMsg } from '../api';

const TIERS = [
  { id: 'diamond', name: 'Diamond', min: 100, range: '100 points and above' },
  { id: 'gold', name: 'Gold', min: 50, range: '50 to 99 points' },
  { id: 'silver', name: 'Silver', min: 0, range: 'Under 50 points' },
];

export const tierFor = (points) => TIERS.find((t) => points >= t.min) || TIERS[TIERS.length - 1];

export default function LoyaltyLookup() {
  const [phone, setPhone] = useState('');
  const [info, setInfo] = useState(null);
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);

  const search = async (event) => {
    event.preventDefault();
    let digits = phone.replace(/\D/g, '');
    if (digits.length === 12 && digits.startsWith('91')) digits = digits.slice(2);
    if (digits.length !== 10) { setError('Enter a 10-digit mobile number.'); setInfo(null); return; }
    setBusy(true); setError('');
    try {
      const { data } = await api.get('/loyalty/points', { params: { phone: digits } });
      setInfo(data);
    } catch (e) { setError(errMsg(e)); setInfo(null); } finally { setBusy(false); }
  };

  const tier = info?.registered ? tierFor(info.points) : null;
  const next = tier && tier.id !== 'diamond' ? TIERS[TIERS.findIndex((t) => t.id === tier.id) - 1] : null;
  const pct = next ? Math.min(100, Math.round(((info.points - tier.min) / (next.min - tier.min)) * 100)) : 100;

  return (
    <div className="loy-page">
      <div className="loy-tiers" aria-label="Reward levels">
        {[...TIERS].reverse().map((t) => (
          <div key={t.id} className={`loy-tier-card ${t.id}${tier?.id === t.id ? ' current' : ''}`}>
            <span className={`loy-medal ${t.id}`} aria-hidden="true">{t.id === 'diamond' ? '◆' : '★'}</span>
            <div><strong>{t.name}</strong><small>{t.range}</small></div>
          </div>
        ))}
      </div>

      <section className="dashboard-panel loy-card" aria-label="Find a customer">
        <div className="dashboard-panel-heading">
          <div><h2>Find a customer</h2><span>Enter the mobile number to see their level and points</span></div>
        </div>
        <form className="loy-search" onSubmit={search}>
          <span className="loy-cc">+91</span>
          <input type="tel" inputMode="numeric" maxLength={14} placeholder="10-digit mobile number" value={phone}
            style={{ flex: 1, minWidth: 180 }} onChange={(e) => setPhone(e.target.value)} />
          <button className="btn" type="submit" disabled={busy}>{busy ? 'Searching...' : 'Check points'}</button>
        </form>
        {error && <div className="alert err" role="alert">{error}</div>}
        {info && !info.registered && <div className="alert warn">No customer found with this mobile number.</div>}
        {info?.registered && (
          <div className={`loy-result ${tier.id}`}>
            <div className="loy-who">
              <span className={`loy-medal big ${tier.id}`} aria-hidden="true">{tier.id === 'diamond' ? '◆' : '★'}</span>
              <div>
                <div className="loy-level">{tier.name} customer</div>
                <div className="loy-sub">{info.name || 'Customer'} · {info.patientRegNo} · +91 {info.phone}</div>
              </div>
              <div className="loy-points"><b>{info.points}</b><small>points</small></div>
            </div>
            <div className="loy-bar" role="progressbar" aria-valuenow={pct} aria-valuemin="0" aria-valuemax="100"><i style={{ width: `${pct}%` }} /></div>
            <div className="loy-note">
              {next ? `${next.min - info.points} more points to reach ${next.name}.` : 'Top level reached.'}
            </div>
            {!info.enabled && <div className="loy-note">Reward points are turned off right now.</div>}
            {info.enabled && (info.redeemableBlocks > 0
              ? <div className="loy-note ok">Can redeem ₹{info.redeemableValue} on the next bill ({info.redeemPoints} points = ₹{info.redeemValue}).</div>
              : <div className="loy-note">— Needs {Math.max(0, info.redeemPoints - info.points)} more points to redeem ({info.redeemPoints} points = ₹{info.redeemValue}).</div>)}
          </div>
        )}
      </section>
    </div>
  );
}

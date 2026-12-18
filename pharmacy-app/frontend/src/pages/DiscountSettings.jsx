import { useEffect, useState } from 'react';
import api, { errMsg } from '../api';

export default function DiscountSettings() {
  const [settings, setSettings] = useState(null);
  const [percent, setPercent] = useState('');
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');
  const [loading, setLoading] = useState(true);
  const [saving, setSaving] = useState(false);
  const [sms, setSms] = useState(null);
  const [smsMsg, setSmsMsg] = useState('');
  const [smsSaving, setSmsSaving] = useState(false);
  const [loy, setLoy] = useState(null);
  const [loyMsg, setLoyMsg] = useState('');
  const [loyErr, setLoyErr] = useState('');
  const [loySaving, setLoySaving] = useState(false);

  useEffect(() => {
    api.get('/settings/loyalty').then(({ data }) => setLoy({
      enabled: data.enabled, pointsPerBill: String(data.pointsPerBill),
      redeemPoints: String(data.redeemPoints), redeemValue: String(data.redeemValue),
      updatedBy: data.updatedBy, updatedAt: data.updatedAt,
    })).catch(() => {});
  }, []);

  const saveLoyalty = async (event) => {
    event.preventDefault();
    setLoySaving(true); setLoyMsg(''); setLoyErr('');
    try {
      const { data } = await api.put('/settings/loyalty', {
        enabled: loy.enabled, pointsPerBill: Number(loy.pointsPerBill),
        redeemPoints: Number(loy.redeemPoints), redeemValue: Number(loy.redeemValue),
      });
      setLoy({ ...loy, updatedBy: data.updatedBy, updatedAt: data.updatedAt });
      setLoyMsg(`Saved. Customers earn ${data.pointsPerBill} points per bill and ${data.redeemPoints} points = ₹${data.redeemValue}.`);
    } catch (e) { setLoyErr(errMsg(e)); } finally { setLoySaving(false); }
  };

  useEffect(() => {
    api.get('/settings/sms').then(({ data }) => setSms(data)).catch(() => {});
  }, []);

  const toggleSms = async (enabled) => {
    setSmsSaving(true);
    setSmsMsg('');
    try {
      const { data } = await api.put('/settings/sms', { billSmsEnabled: enabled });
      setSms(data);
      setSmsMsg(enabled ? 'Bill SMS is ON. Customers will get an SMS when a bill is created.' : 'Bill SMS is OFF. No SMS will be sent when a bill is created.');
    } catch (e) {
      setSmsMsg(errMsg(e));
    } finally {
      setSmsSaving(false);
    }
  };

  useEffect(() => {
    api.get('/settings/discount-limit')
      .then(({ data }) => {
        setSettings(data);
        setPercent(String(data.pharmacistDiscountPercent));
      })
      .catch((e) => setError(errMsg(e)))
      .finally(() => setLoading(false));
  }, []);

  const save = async (event) => {
    event.preventDefault();
    const value = Number(percent);
    const maxAllowed = settings?.adminDiscountPercent ?? 50;
    if (!Number.isInteger(value) || value < 0 || value > maxAllowed) {
      setError(`Enter a whole-number discount limit between 0% and ${maxAllowed}%.`);
      return;
    }
    setSaving(true);
    setError('');
    setNotice('');
    try {
      const { data } = await api.put('/settings/discount-limit', { pharmacistDiscountPercent: value });
      setSettings(data);
      setPercent(String(data.pharmacistDiscountPercent));
      setNotice(`Pharmacist discount limit saved at ${data.pharmacistDiscountPercent}%.`);
    } catch (e) {
      setError(errMsg(e));
    } finally {
      setSaving(false);
    }
  };

  return (
    <>
      <div className="head">
        <div>
          <h1>Discount limits</h1>
          <p className="import-help">Set the maximum discount pharmacists can apply to a medicine.</p>
        </div>
      </div>
      <section className="panel stack">
        <h2>Pharmacist discount limit</h2>
        {loading && <div className="empty">Loading discount settings...</div>}
        {error && <div className="alert err" role="alert">{error}</div>}
        {notice && <div className="alert ok" role="status">{notice}</div>}
        {!loading && (
          <form className="stack" onSubmit={save}>
            <label className="f" htmlFor="pharmacist-discount-percent">Maximum discount (%)</label>
            <input id="pharmacist-discount-percent" type="number" min="0"
              max={settings?.adminDiscountPercent ?? 50} step="1"
              required value={percent} onChange={(event) => setPercent(event.target.value)} />
            <p className="import-help">
              Pharmacists can apply discounts up to this percentage of the medicine MRP.
              The limit cannot exceed {settings?.adminDiscountPercent ?? 50}%. Changes are saved for the pharmacy.
            </p>
            <button className="btn" type="submit" disabled={saving || loading}>
              {saving ? 'Saving...' : 'Save discount limit'}
            </button>
          </form>
        )}
        {settings?.updatedAt && (
          <small className="checkout-help">Last updated by {settings.updatedBy} · {new Date(settings.updatedAt).toLocaleString()}</small>
        )}
        {settings && (
          <small className="checkout-help">Other staff limit: {settings.staffDiscountPercent}% · Admin limit: {settings.adminDiscountPercent}%</small>
        )}
      </section>
      <section className="panel stack">
        <h2>Bill SMS to customers</h2>
        <p className="import-help">Turn this on to send the customer an SMS with the bill amount every time a bill is created. Turn it off to stop all bill SMS for the pharmacy.</p>
        {sms && (
          <label style={{ display: 'flex', alignItems: 'center', gap: 10, cursor: 'pointer' }}>
            <input type="checkbox" style={{ width: 'auto', margin: 0 }} checked={sms.billSmsEnabled}
              disabled={smsSaving} onChange={(e) => toggleSms(e.target.checked)} />
            <strong>{sms.billSmsEnabled ? 'SMS enabled' : 'SMS disabled'}</strong>
          </label>
        )}
        {smsMsg && <div className="alert ok" role="status">{smsMsg}</div>}
        {sms?.updatedAt && <small className="checkout-help">Last updated by {sms.updatedBy} · {new Date(sms.updatedAt).toLocaleString()}</small>}
      </section>
      <section className="panel stack">
        <h2>Customer reward points</h2>
        <p className="import-help">Customers earn points on every bill and can use them as a discount on a later bill. Only an admin can change these rules.</p>
        {loy && (
          <form className="stack" onSubmit={saveLoyalty}>
            <label style={{ display: 'flex', alignItems: 'center', gap: 10, cursor: 'pointer' }}>
              <input type="checkbox" style={{ width: 'auto', margin: 0 }} checked={loy.enabled}
                onChange={(e) => setLoy({ ...loy, enabled: e.target.checked })} />
              <strong>{loy.enabled ? 'Reward points are ON' : 'Reward points are OFF'}</strong>
            </label>
            <label className="f" htmlFor="loy-per-bill">Points earned on each bill</label>
            <input id="loy-per-bill" type="number" min="0" max="1000" step="1" required value={loy.pointsPerBill}
              onChange={(e) => setLoy({ ...loy, pointsPerBill: e.target.value })} />
            <label className="f" htmlFor="loy-redeem-points">Points needed to redeem</label>
            <input id="loy-redeem-points" type="number" min="1" step="1" required value={loy.redeemPoints}
              onChange={(e) => setLoy({ ...loy, redeemPoints: e.target.value })} />
            <label className="f" htmlFor="loy-redeem-value">Discount for those points (₹)</label>
            <input id="loy-redeem-value" type="number" min="1" step="0.01" required value={loy.redeemValue}
              onChange={(e) => setLoy({ ...loy, redeemValue: e.target.value })} />
            <p className="import-help">
              Example: {loy.pointsPerBill || 0} points on every bill, and {loy.redeemPoints || 0} points = ₹{loy.redeemValue || 0} off.
              Points can be used in blocks of {loy.redeemPoints || 0}.
            </p>
            {loyErr && <div className="alert err" role="alert">{loyErr}</div>}
            {loyMsg && <div className="alert ok" role="status">{loyMsg}</div>}
            <button className="btn" type="submit" disabled={loySaving}>{loySaving ? 'Saving...' : 'Save reward rules'}</button>
            {loy.updatedAt && <small className="checkout-help">Last updated by {loy.updatedBy} · {new Date(loy.updatedAt).toLocaleString()}</small>}
          </form>
        )}
      </section>
    </>
  );
}

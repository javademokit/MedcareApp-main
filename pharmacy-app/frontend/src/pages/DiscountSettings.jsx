import { useEffect, useState } from 'react';
import api, { errMsg } from '../api';

export default function DiscountSettings() {
  const [settings, setSettings] = useState(null);
  const [percent, setPercent] = useState('');
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');
  const [loading, setLoading] = useState(true);
  const [saving, setSaving] = useState(false);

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
    </>
  );
}

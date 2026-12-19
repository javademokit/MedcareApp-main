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

  const [tab, setTab] = useState('discount');
  const [smsTo, setSmsTo] = useState('');
  const [smsTestMsg, setSmsTestMsg] = useState('');
  const [smsTestErr, setSmsTestErr] = useState('');
  const [smsTesting, setSmsTesting] = useState(false);
  const testSms = async () => {
    setSmsTesting(true); setSmsTestMsg(''); setSmsTestErr('');
    try {
      await api.post('/settings/sms/test', { phone: smsTo });
      setSmsTestMsg(`Test SMS sent to ${smsTo}. It should arrive within a minute.`);
    } catch (e) { setSmsTestErr(errMsg(e)); } finally { setSmsTesting(false); }
  };
  const [ai, setAi] = useState(null);
  const [aiKey, setAiKey] = useState('');
  const [aiMsg, setAiMsg] = useState('');
  const [aiErr, setAiErr] = useState('');
  const [aiBusy, setAiBusy] = useState(false);
  useEffect(() => { api.get('/settings/ai').then(({ data }) => setAi(data)).catch(() => {}); }, []);
  const saveAi = async (event) => {
    event.preventDefault();
    setAiBusy(true); setAiMsg(''); setAiErr('');
    try {
      const { data } = await api.put('/settings/ai', { apiKey: aiKey || null, model: ai.model });
      setAi(data); setAiKey(''); setAiMsg('Saved. You can now use Scan purchase bill.');
    } catch (e) { setAiErr(errMsg(e)); } finally { setAiBusy(false); }
  };
  const [em, setEm] = useState(null);
  const [emPw, setEmPw] = useState('');
  const [emTo, setEmTo] = useState('');
  const [emMsg, setEmMsg] = useState('');
  const [emErr, setEmErr] = useState('');
  const [emBusy, setEmBusy] = useState('');

  useEffect(() => {
    api.get('/settings/email').then(({ data }) => { setEm(data); setEmTo(data.username || ''); }).catch(() => {});
  }, []);

  const saveEmail = async (event) => {
    event.preventDefault();
    setEmBusy('save'); setEmMsg(''); setEmErr('');
    try {
      const { data } = await api.put('/settings/email', {
        host: em.host, port: Number(em.port), username: em.username, password: emPw || null,
        fromName: em.fromName, starttls: em.starttls,
      });
      setEm(data); setEmPw('');
      setEmMsg('Email settings saved. Send a test email to check them.');
    } catch (e) { setEmErr(errMsg(e)); } finally { setEmBusy(''); }
  };

  const testEmail = async () => {
    setEmBusy('test'); setEmMsg(''); setEmErr('');
    try {
      await api.post('/settings/email/test', { to: emTo });
      setEmMsg(`Test email sent to ${emTo}. Check the inbox.`);
    } catch (e) { setEmErr(errMsg(e)); } finally { setEmBusy(''); }
  };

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

  const tabs = [
    ['discount', 'Discount limit'],
    ['points', 'Reward points'],
    ['sms', 'Bill SMS'],
    ['email', 'Email (Gmail)'],
    ['ai', 'AI (ChatGPT)'],
  ];
  const usePreset = () => setEm({ ...em, host: 'smtp.gmail.com', port: 587, starttls: true });

  return (
    <>
      <div className="head">
        <div>
          <h1>Settings</h1>
          <p className="import-help">Rules and connections for your pharmacy. Only an admin can change these.</p>
        </div>
      </div>

      <div className="set-tabs" role="tablist">
        {tabs.map(([k, t]) => (
          <button key={k} role="tab" aria-selected={tab === k} className={tab === k ? 'on' : ''} onClick={() => setTab(k)}>{t}</button>
        ))}
      </div>

      {tab === 'discount' && (
        <section className="set-card">
          <h2>Pharmacist discount limit</h2>
          <p className="import-help">The most a pharmacist can take off a medicine's MRP while billing.</p>
          {loading && <div className="empty">Loading discount settings...</div>}
          {error && <div className="alert err" role="alert">{error}</div>}
          {notice && <div className="alert ok" role="status">{notice}</div>}
          {!loading && (
            <form className="set-form" onSubmit={save}>
              <label className="f" htmlFor="pharmacist-discount-percent">Maximum discount (%)
                <input id="pharmacist-discount-percent" type="number" min="0"
                  max={settings?.adminDiscountPercent ?? 50} step="1"
                  required value={percent} onChange={(event) => setPercent(event.target.value)} />
              </label>
              <p className="import-help">Up to {settings?.adminDiscountPercent ?? 50}% is allowed. Changes apply to the whole pharmacy.</p>
              <div><button className="btn" type="submit" disabled={saving || loading}>{saving ? 'Saving...' : 'Save discount limit'}</button></div>
            </form>
          )}
          {settings?.updatedAt && <small className="checkout-help">Last updated by {settings.updatedBy} · {new Date(settings.updatedAt).toLocaleString()}</small>}
          {settings && <small className="checkout-help">Other staff limit: {settings.staffDiscountPercent}% · Admin limit: {settings.adminDiscountPercent}%</small>}
        </section>
      )}

      {tab === 'points' && (
        <section className="set-card">
          <h2>Customer reward points</h2>
          <p className="import-help">Customers earn points on every bill and use them as a discount on a later bill.</p>
          {loy && (
            <form className="set-form" onSubmit={saveLoyalty}>
              <label className="set-switch">
                <input type="checkbox" checked={loy.enabled} onChange={(e) => setLoy({ ...loy, enabled: e.target.checked })} />
                <span className="track" /><strong>{loy.enabled ? 'Reward points are on' : 'Reward points are off'}</strong>
              </label>
              <div className="set-grid">
                <label className="f" htmlFor="loy-per-bill">Points earned on each bill
                  <input id="loy-per-bill" type="number" min="0" max="1000" step="1" required value={loy.pointsPerBill}
                    onChange={(e) => setLoy({ ...loy, pointsPerBill: e.target.value })} />
                </label>
                <label className="f" htmlFor="loy-redeem-points">Points needed to redeem
                  <input id="loy-redeem-points" type="number" min="1" step="1" required value={loy.redeemPoints}
                    onChange={(e) => setLoy({ ...loy, redeemPoints: e.target.value })} />
                </label>
                <label className="f" htmlFor="loy-redeem-value">Discount for those points (₹)
                  <input id="loy-redeem-value" type="number" min="1" step="0.01" required value={loy.redeemValue}
                    onChange={(e) => setLoy({ ...loy, redeemValue: e.target.value })} />
                </label>
              </div>
              <p className="set-example">Example: {loy.pointsPerBill || 0} points on every bill, and {loy.redeemPoints || 0} points = ₹{loy.redeemValue || 0} off, used in blocks of {loy.redeemPoints || 0}.</p>
              {loyErr && <div className="alert err" role="alert">{loyErr}</div>}
              {loyMsg && <div className="alert ok" role="status">{loyMsg}</div>}
              <div><button className="btn" type="submit" disabled={loySaving}>{loySaving ? 'Saving...' : 'Save reward rules'}</button></div>
              {loy.updatedAt && <small className="checkout-help">Last updated by {loy.updatedBy} · {new Date(loy.updatedAt).toLocaleString()}</small>}
            </form>
          )}
        </section>
      )}

      {tab === 'sms' && (
        <section className="set-card">
          <h2>Bill SMS to customers</h2>
          <p className="import-help">Send the customer an SMS with the bill amount every time a bill is created.</p>
          {sms && (
            <label className="set-switch">
              <input type="checkbox" checked={sms.billSmsEnabled} disabled={smsSaving} onChange={(e) => toggleSms(e.target.checked)} />
              <span className="track" /><strong>{sms.billSmsEnabled ? 'SMS is on' : 'SMS is off'}</strong>
            </label>
          )}
          {smsMsg && <div className="alert ok" role="status">{smsMsg}</div>}
          {sms?.updatedAt && <small className="checkout-help">Last updated by {sms.updatedBy} · {new Date(sms.updatedAt).toLocaleString()}</small>}
          <div className="set-howto" style={{ width: '100%' }}>
            <b>Check that SMS works</b>
            <span>Sends one short test message using the Twilio details in your configuration file. No bill is created.</span>
            <div className="set-actions">
              <input className="set-test" type="tel" inputMode="numeric" maxLength={13} placeholder="10-digit mobile number" value={smsTo}
                onChange={(e) => setSmsTo(e.target.value.replace(/[^\d+]/g, ''))} />
              <button type="button" className="btn" disabled={smsTesting || smsTo.length < 10} onClick={testSms}>{smsTesting ? 'Sending...' : 'Send test SMS'}</button>
            </div>
            {smsTestErr && <div className="alert err" role="alert" style={{ width: '100%' }}>{smsTestErr}</div>}
            {smsTestMsg && <div className="alert ok" role="status" style={{ width: '100%' }}>{smsTestMsg}</div>}
          </div>
        </section>
      )}

      {tab === 'ai' && (
        <section className="set-card">
          <h2>AI (ChatGPT)</h2>
          <p className="import-help">Lets the pharmacy read supplier invoice photos with ChatGPT. Photos are sent to OpenAI only when someone uses Scan purchase bill.</p>
          {ai && <div className={'set-status ' + (ai.keySet ? 'ok' : 'warn')}>{ai.keySet ? 'Key saved. ChatGPT is ready.' : 'Not set up yet. Paste your OpenAI key below.'}</div>}
          {ai && (
            <form className="set-form" onSubmit={saveAi}>
              <div className="set-howto">
                <b>How to get an OpenAI key</b>
                <ol>
                  <li>Sign in at platform.openai.com and add a little credit under Billing.</li>
                  <li>Open API keys, create a new key, and copy it (it starts with sk-).</li>
                  <li>Paste it below. It is shown only once by OpenAI, so keep a copy.</li>
                </ol>
              </div>
              <div className="set-grid">
                <label className="f">OpenAI API key {ai.keySet && <small>(saved, leave empty to keep)</small>}
                  <input type="password" autoComplete="new-password" placeholder={ai.keySet ? '••••••••••••••••••••' : 'sk-...'}
                    value={aiKey} onChange={(e) => setAiKey(e.target.value)} />
                </label>
                <label className="f">Model
                  <select value={ai.model} onChange={(e) => setAi({ ...ai, model: e.target.value })}>
                    {ai.models.map((m) => <option key={m} value={m}>{m}{m === 'gpt-4o' ? ' (best for invoices)' : m.endsWith('mini') ? ' (cheaper)' : ''}</option>)}
                  </select>
                </label>
              </div>
              {aiErr && <div className="alert err" role="alert">{aiErr}</div>}
              {aiMsg && <div className="alert ok" role="status">{aiMsg}</div>}
              <div><button className="btn" type="submit" disabled={aiBusy}>{aiBusy ? 'Saving...' : 'Save AI settings'}</button></div>
              {ai.updatedAt && <small className="checkout-help">Last updated by {ai.updatedBy} · {new Date(ai.updatedAt).toLocaleString()}</small>}
            </form>
          )}
        </section>
      )}

      {tab === 'email' && (
        <section className="set-card">
          <h2>Email (Gmail)</h2>
          <p className="import-help">Used to email purchase orders to suppliers as PDF or Excel.</p>
          {em && (
            <div className={'set-status ' + (em.configured ? 'ok' : 'warn')}>
              {em.configured ? `Connected as ${em.username}` : 'Not set up yet. Fill in the details below.'}
            </div>
          )}
          {em && (
            <form className="set-form" onSubmit={saveEmail}>
              <div className="set-howto">
                <b>How to get a Gmail App Password</b>
                <ol>
                  <li>Open your Google account, then Security, and turn on 2-Step Verification.</li>
                  <li>Search for "App passwords", create one named "Pharmacy", and copy the 16 letters.</li>
                  <li>Paste it below. Your normal Gmail password will not work.</li>
                </ol>
                <button type="button" className="btn ghost sm" onClick={usePreset}>Use Gmail settings</button>
              </div>
              <div className="set-grid">
                <label className="f">Email address (sends from)
                  <input type="email" required placeholder="yourpharmacy@gmail.com" value={em.username}
                    onChange={(e) => setEm({ ...em, username: e.target.value })} />
                </label>
                <label className="f">App password {em.passwordSet && <small>(saved, leave empty to keep)</small>}
                  <input type="password" autoComplete="new-password" placeholder={em.passwordSet ? '••••••••••••••••' : '16-letter app password'}
                    value={emPw} onChange={(e) => setEmPw(e.target.value)} />
                </label>
                <label className="f">Sender name
                  <input placeholder="Sri SAI Pharmacy" value={em.fromName} onChange={(e) => setEm({ ...em, fromName: e.target.value })} />
                </label>
                <label className="f">SMTP server
                  <input required value={em.host} onChange={(e) => setEm({ ...em, host: e.target.value })} />
                </label>
                <label className="f">Port
                  <input type="number" required min="1" max="65535" value={em.port} onChange={(e) => setEm({ ...em, port: e.target.value })} />
                </label>
                <label className="set-switch inline">
                  <input type="checkbox" checked={em.starttls} onChange={(e) => setEm({ ...em, starttls: e.target.checked })} />
                  <span className="track" /><strong>Secure connection (STARTTLS)</strong>
                </label>
              </div>
              {emErr && <div className="alert err" role="alert">{emErr}</div>}
              {emMsg && <div className="alert ok" role="status">{emMsg}</div>}
              <div className="set-actions">
                <button className="btn" type="submit" disabled={emBusy === 'save'}>{emBusy === 'save' ? 'Saving...' : 'Save email settings'}</button>
                <input className="set-test" type="email" placeholder="Send a test to…" value={emTo} onChange={(e) => setEmTo(e.target.value)} />
                <button type="button" className="btn ghost" disabled={!em.configured || emBusy === 'test'} onClick={testEmail}>
                  {emBusy === 'test' ? 'Sending...' : 'Send test email'}
                </button>
              </div>
              {em.updatedAt && <small className="checkout-help">Last updated by {em.updatedBy} · {new Date(em.updatedAt).toLocaleString()}</small>}
            </form>
          )}
        </section>
      )}
    </>
  );
}

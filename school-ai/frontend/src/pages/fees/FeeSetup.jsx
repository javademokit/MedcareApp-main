import { useCallback, useEffect, useState } from 'react';
import api, { errorText } from '../../api.js';
import { attempt, rupees } from '../../money.jsx';

const TYPES = { ONE_TIME: 'Once, at admission', YEARLY: 'Every year, in the first bill', INSTALMENT: 'Split over the instalments' };
const STARTER = [{ name: 'Admission fee', type: 'ONE_TIME', amount: '' }, { name: 'Caution deposit', type: 'ONE_TIME', amount: '', refundable: true }, { name: 'Annual fee', type: 'YEARLY', amount: '' }, { name: 'Tuition fee', type: 'INSTALMENT', amount: '', discount: true }];
const num = (v) => Number(v || 0);

export default function FeeSetup({ year, years }) {
  const [plan, setPlan] = useState(null);
  const [list, setList] = useState([]);
  const [open, setOpen] = useState(null);
  const [error, setError] = useState('');
  const [msg, setMsg] = useState('');
  const [busy, setBusy] = useState(false);
  const [from, setFrom] = useState(years.find((y) => y < year) || '');
  const [increase, setIncrease] = useState(0);
  const ui = { setBusy, setError, setMsg };

  const load = useCallback(async () => {
    try {
      const [p, c] = await Promise.all([api.get('/finance/plan', { params: { year } }), api.get('/finance/class-fees', { params: { year } })]);
      setPlan(p.data); setList(c.data);
    } catch (e) { setError(errorText(e)); }
  }, [year]);
  useEffect(() => { load(); }, [load]);
  if (!plan) return <section className="card">{error ? <p className="error">{error}</p> : <p className="muted">Loading…</p>}</section>;

  const set = (k) => (e) => setPlan({ ...plan, [k]: e.target.value });
  const row = (k, i, f) => (e) => setPlan({ ...plan, [k]: plan[k].map((x, n) => (n === i ? { ...x, [f]: e.target.value } : x)) });
  const drop = (k, i) => setPlan({ ...plan, [k]: plan[k].filter((_, n) => n !== i) });
  const y = Number(year.slice(0, 4));
  const quarters = () => setPlan({ ...plan, instalments: [['Quarter 1', `${y}-04-10`], ['Quarter 2', `${y}-07-10`], ['Quarter 3', `${y}-10-10`], ['Quarter 4', `${y + 1}-01-10`]].map(([name, dueDate]) => ({ name, dueDate })) });
  const savePlan = () => attempt(ui, async () => {
    const body = { ...plan, transport: plan.transport.map((t) => ({ ...t, amount: num(t.amount) })) };
    ['applicationFee', 'siblingPercent', 'staffPercent', 'fullPaymentPercent', 'lateFeePerDay', 'lateFeeGraceDays', 'lateFeeMax', 'chequeBounceCharge', 'daysToPay'].forEach((k) => { body[k] = num(plan[k]); });
    setPlan((await api.put('/finance/plan', body)).data); return 'Rules saved.';
  }, errorText);
  const saveClass = () => attempt(ui, async () => {
    await api.put('/finance/class-fees', { ...open, year, seats: num(open.seats), minAge: num(open.minAge), heads: open.heads.map((h) => ({ name: h.name, type: h.type, amount: num(h.amount), discount: !!h.discount, refundable: h.type === 'ONE_TIME' && !!h.refundable })) });
    setOpen(null); await load(); return 'Class fees saved.';
  }, errorText);
  const copy = () => attempt(ui, async () => { const r = await api.post('/finance/copy-year', { year: from, toYear: year, increase: num(increase) }); await load(); return `Copied ${r.data.classes} classes from ${from}.`; }, errorText);
  const field = (k, label, props) => <label>{label}<input type="number" min="0" value={plan[k]} onChange={set(k)} {...props} /></label>;
  const head = (i, f, v) => setOpen({ ...open, heads: open.heads.map((h, n) => (n === i ? { ...h, [f]: v } : h)) });

  return (
    <>
      {msg && <p className="ok-text" role="status">{msg}</p>}{error && <p className="error" role="alert">{error}</p>}
      {from && !list.length && <section className="card callout"><h2>Copy from last year</h2><div className="row"><label className="inline">Year<select value={from} onChange={(e) => setFrom(e.target.value)}>{years.filter((v) => v < year).map((v) => <option key={v}>{v}</option>)}</select></label><label className="inline">Raise fees by %<input type="number" min="0" max="100" value={increase} onChange={(e) => setIncrease(e.target.value)} style={{ width: 80 }} /></label><button className="btn" onClick={copy} disabled={busy}>Copy</button></div></section>}

      <section className="card">
        <h2>Instalments and rules for {year}</h2>
        <div className="grid2">
          <div className="stack"><h3>Instalments</h3>
            <table><tbody>{plan.instalments.map((x, i) => <tr key={i}><td><input aria-label="Instalment name" value={x.name} onChange={row('instalments', i, 'name')} /></td><td><input aria-label="Due date" type="date" value={x.dueDate} onChange={row('instalments', i, 'dueDate')} /></td><td><button className="link danger" onClick={() => drop('instalments', i)}>Remove</button></td></tr>)}</tbody></table>
            <div className="row"><button className="btn ghost sm" onClick={() => setPlan({ ...plan, instalments: [...plan.instalments, { name: `Instalment ${plan.instalments.length + 1}`, dueDate: '' }] })}>Add instalment</button>{!plan.instalments.length && <button className="btn ghost sm" onClick={quarters}>Use 4 quarters</button>}</div></div>
          <div className="stack"><h3>Transport, yearly amount</h3>
            <table><tbody>{plan.transport.map((x, i) => <tr key={i}><td><input aria-label="Distance or route" placeholder="0 to 5 km" value={x.name} onChange={row('transport', i, 'name')} /></td><td><input aria-label="Yearly amount" type="number" min="1" value={x.amount} onChange={row('transport', i, 'amount')} style={{ width: 110 }} /></td><td><button className="link danger" onClick={() => drop('transport', i)}>Remove</button></td></tr>)}</tbody></table>
            <div className="row"><button className="btn ghost sm" onClick={() => setPlan({ ...plan, transport: [...plan.transport, { name: '', amount: '' }] })}>Add distance or route</button></div></div>
        </div>
        <div className="fields">
          {field('applicationFee', 'Application form fee (₹)')}{field('siblingPercent', 'Sibling discount (%)')}{field('staffPercent', 'Staff child discount (%)')}{field('fullPaymentPercent', 'Full-year payment discount (%)')}
          {field('lateFeePerDay', 'Late fee per day (₹)')}{field('lateFeeGraceDays', 'Late fee starts after (days)')}{field('lateFeeMax', 'Late fee limit per bill (₹), 0 for none')}{field('chequeBounceCharge', 'Cheque bounce charge (₹)')}
          {field('daysToPay', 'Days to pay a new bill or accept an offer')}<label>Count age on<input type="date" value={plan.ageAsOn || ''} onChange={set('ageAsOn')} /></label>
        </div>
        <div className="row"><button className="btn" onClick={savePlan} disabled={busy}>Save rules</button></div>
      </section>

      <section className="card">
        <div className="row between"><h2>Fees by class</h2>{!open && <button className="btn ghost sm" onClick={() => setOpen({ className: '', seats: '', minAge: '', heads: STARTER, isNew: true })}>Add class</button>}</div>
        <table><thead><tr><th>Class</th><th className="num">Seats</th><th className="num">Minimum age</th><th>Fees</th><th className="num">New student</th><th className="num">Continuing</th><th /></tr></thead>
          <tbody>{list.map((c) => { const all = c.heads.reduce((n, h) => n + h.amount, 0); const once = c.heads.filter((h) => h.type === 'ONE_TIME').reduce((n, h) => n + h.amount, 0); return (
            <tr key={c.id}><td>{c.className}</td><td className="num">{c.seats || '—'}</td><td className="num">{c.minAge || '—'}</td><td>{c.heads.map((h) => `${h.name} ${rupees(h.amount)}`).join(', ')}</td><td className="num">{rupees(all)}</td><td className="num">{rupees(all - once)}</td><td><button className="link" onClick={() => setOpen(c)}>Edit</button></td></tr>); })}
            {!list.length && <tr><td colSpan="7" className="muted">No class fees yet.</td></tr>}</tbody></table>
        {open && <div className="sub">
          <h2>{open.isNew ? 'New class' : `Class ${open.className}`}</h2>
          <div className="fields"><label>Class<input value={open.className} disabled={!open.isNew} onChange={(e) => setOpen({ ...open, className: e.target.value })} /></label><label>Seats, 0 for no limit<input type="number" min="0" value={open.seats} onChange={(e) => setOpen({ ...open, seats: e.target.value })} /></label><label>Minimum age in years, 0 to skip<input type="number" min="0" value={open.minAge} onChange={(e) => setOpen({ ...open, minAge: e.target.value })} /></label></div>
          <table><thead><tr><th>Fee</th><th>Yearly amount (₹)</th><th>Charged</th><th>Discounts apply</th><th>Refundable</th><th /></tr></thead>
            <tbody>{open.heads.map((h, i) => <tr key={i}><td><input aria-label="Fee name" value={h.name} onChange={(e) => head(i, 'name', e.target.value)} /></td><td><input aria-label={`${h.name} amount`} type="number" min="1" value={h.amount} onChange={(e) => head(i, 'amount', e.target.value)} style={{ width: 120 }} /></td>
              <td><select aria-label={`${h.name} charged`} value={h.type} onChange={(e) => head(i, 'type', e.target.value)}>{Object.entries(TYPES).map(([k, v]) => <option key={k} value={k}>{v}</option>)}</select></td>
              <td><input aria-label={`Discount on ${h.name}`} type="checkbox" checked={!!h.discount} onChange={(e) => head(i, 'discount', e.target.checked)} /></td><td><input aria-label={`${h.name} refundable`} type="checkbox" disabled={h.type !== 'ONE_TIME'} checked={h.type === 'ONE_TIME' && !!h.refundable} onChange={(e) => head(i, 'refundable', e.target.checked)} /></td>
              <td><button className="link danger" onClick={() => setOpen({ ...open, heads: open.heads.filter((_, n) => n !== i) })}>Remove</button></td></tr>)}</tbody></table>
          <div className="row"><button className="btn ghost sm" onClick={() => setOpen({ ...open, heads: [...open.heads, { name: '', type: 'YEARLY', amount: '' }] })}>Add fee</button></div>
          <div className="row"><button className="btn" onClick={saveClass} disabled={busy}>Save class fees</button><button className="link" onClick={() => setOpen(null)}>Cancel</button></div>
        </div>}
        <p className="muted">Bills already created keep their amounts when you change the setup.</p>
      </section>
    </>
  );
}

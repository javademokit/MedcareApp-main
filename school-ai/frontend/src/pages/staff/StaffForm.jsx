import { useState } from 'react';
import { rupees, todayIso } from '../../money.jsx';

export const newStaff = () => ({ kind: 'TEACHER', name: '', designation: '', staffNo: '', subjects: '', classTeacherOf: '', qualification: '', phone: '', email: '', address: '', joinedOn: todayIso(), bankName: '', accountNo: '', ifsc: '', pan: '',
  earnings: [{ name: 'Basic', amount: '' }], deductions: [] });

export default function StaffForm({ start, busy, onSave, onCancel, label }) {
  const [f, setF] = useState(start);
  const set = (k) => (e) => setF({ ...f, [k]: e.target.value });
  const field = (k, text, more) => <label>{text}<input value={f[k] || ''} onChange={set(k)} {...more} /></label>;
  const sum = (k) => f[k].reduce((n, l) => n + Number(l.amount || 0), 0);
  const clean = (list) => list.filter((l) => l.name.trim() || l.amount).map((l) => ({ name: l.name, amount: Number(l.amount || 0) }));
  const submit = (e) => {
    e.preventDefault();
    // An unused first line is not a mistake.
    onSave({ ...f, earnings: clean(f.earnings.filter((l) => !(l.name === 'Basic' && !l.amount))), deductions: clean(f.deductions) });
  };
  const teacher = f.kind === 'TEACHER';
  return (
    <form className="stack" onSubmit={submit}>
      <div className="fields">
        <label>Type<select value={f.kind} onChange={set('kind')}><option value="TEACHER">Teacher</option><option value="STAFF">Other staff</option></select></label>
        {field('name', 'Name', { required: true })}
        {field('designation', 'Job title', { required: true, placeholder: teacher ? 'Maths teacher' : 'Accountant' })}
        {field('staffNo', 'Staff no.', { placeholder: 'Made automatically' })}
        {teacher && field('subjects', 'Subjects', { placeholder: 'Maths, Science' })}
        {teacher && field('classTeacherOf', 'Class teacher of', { placeholder: '8 A' })}
        {field('qualification', 'Qualification')}
        {field('phone', 'Mobile', { inputMode: 'tel' })}
        {field('email', 'Email', { type: 'email' })}
        {field('address', 'Address')}
        {field('joinedOn', 'Joined on', { type: 'date', required: true })}
      </div>
      <div className="grid2 sub">
        <Lines title="Monthly salary" hint="Such as Basic, HRA or Travel" list={f.earnings} onChange={(v) => setF({ ...f, earnings: v })} />
        <Lines title="Monthly deductions" hint="Such as PF, ESI, professional tax or TDS" list={f.deductions} onChange={(v) => setF({ ...f, deductions: v })} />
      </div>
      <p><strong>Salary {rupees(sum('earnings'))}, less {rupees(sum('deductions'))}, take-home {rupees(sum('earnings') - sum('deductions'))} a month</strong></p>
      <div className="fields sub">{field('bankName', 'Bank')}{field('accountNo', 'Account no.', { inputMode: 'numeric', autoComplete: 'off' })}{field('ifsc', 'IFSC', { autoComplete: 'off' })}{field('pan', 'PAN', { autoComplete: 'off' })}</div>
      <div className="row"><button className="btn" disabled={busy}>{label}</button>{onCancel && <button type="button" className="btn ghost" onClick={onCancel}>Cancel</button>}</div>
    </form>
  );
}

function Lines({ title, hint, list, onChange }) {
  const put = (i, k, v) => onChange(list.map((l, n) => (n === i ? { ...l, [k]: v } : l)));
  return (
    <div className="lines"><h3>{title}</h3><p className="muted">{hint}</p>
      {list.map((l, i) => <div className="line" key={i}><input aria-label={`${title}, name ${i + 1}`} value={l.name} onChange={(e) => put(i, 'name', e.target.value)} /><input aria-label={`${title}, amount ${i + 1}`} type="number" min="1" step="1" placeholder="₹" value={l.amount} onChange={(e) => put(i, 'amount', e.target.value)} /><button type="button" className="link danger" onClick={() => onChange(list.filter((_, n) => n !== i))}>Remove</button></div>)}
      <div><button type="button" className="btn ghost sm" onClick={() => onChange([...list, { name: '', amount: '' }])}>Add line</button></div></div>
  );
}

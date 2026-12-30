import { useEffect, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import api, { errorText } from '../../api.js';
import Printed from '../../Printed.jsx';
import { day, rupees } from '../../money.jsx';
import { monthName, PAY_MODES } from './Salary.jsx';

export default function Payslip() {
  const { month, id } = useParams();
  const [d, setD] = useState(null);
  const [error, setError] = useState('');
  useEffect(() => { api.get('/salary/slip', { params: { month, staffId: id } }).then((r) => setD(r.data)).catch((e) => setError(errorText(e))); }, [month, id]);
  const back = `/staff?tab=salary&month=${month}`;
  if (!d) return <div className="page"><h1>Payslip</h1>{error ? <p className="error">{error}</p> : <p className="muted">Loading…</p>}<Link to={back}>Back to salary</Link></div>;
  const p = d.slip;
  const add = [...p.earnings, ...(p.bonus ? [{ name: 'Bonus or arrears', amount: p.bonus }] : [])];
  const cut = [...(p.lossOfPay ? [{ name: `Loss of pay (${p.unpaidDays + p.daysNotEmployed} ${p.unpaidDays + p.daysNotEmployed === 1 ? 'day' : 'days'})`, amount: p.lossOfPay }] : []), ...p.deductions, ...(p.otherDeduction ? [{ name: 'Other deduction', amount: p.otherDeduction }] : [])];
  const table = (title, rows, sum) => <table><thead><tr><th>{title}</th><th className="num">Amount</th></tr></thead><tbody>{rows.map((l) => <tr key={l.name}><td>{l.name}</td><td className="num">{rupees(l.amount)}</td></tr>)}{!rows.length && <tr><td>None</td><td className="num">{rupees(0)}</td></tr>}</tbody><tfoot><tr><th>Total</th><th className="num">{rupees(sum)}</th></tr></tfoot></table>;
  return (
    <Printed back={back} backText="Back to salary" selector=".receipt" name={`Payslip ${p.staffName} ${monthName(month)}`}>
      <div className="receipts"><article className="receipt slip">
        {!p.paid && <div className="watermark" aria-hidden="true">NOT PAID</div>}
        <header><div><h2>{d.school.schoolName}</h2><p>{[d.school.address, d.school.phone && `Phone ${d.school.phone}`].filter(Boolean).join('  |  ')}</p></div><div className="right"><h3>Payslip</h3><p>{monthName(month)}</p></div></header>
        <dl><div><dt>Name</dt><dd>{p.staffName}</dd></div><div><dt>Payslip no.</dt><dd>{p.slipNo || '—'}</dd></div><div><dt>Staff no.</dt><dd>{p.staffNo}</dd></div><div><dt>Job title</dt><dd>{p.designation}</dd></div>
          <div><dt>Bank account</dt><dd>{p.account ? `${p.bankName || ''} ending ${p.account}`.trim() : '—'}</dd></div><div><dt>PAN</dt><dd>{p.pan || '—'}</dd></div><div><dt>Paid days</dt><dd>{p.monthDays - p.daysNotEmployed - p.unpaidDays} of {p.monthDays}</dd></div><div><dt>Paid on</dt><dd>{p.paid ? `${day(p.paidOn)}, ${PAY_MODES[p.mode]}${p.reference ? `, ${p.reference}` : ''}` : 'Not paid yet'}</dd></div></dl>
        <div className="two">{table('Earnings', add, p.gross + p.bonus)}{table('Deductions', cut, p.totalDeductions)}</div>
        <div className="net"><span>Take-home pay</span><span>{rupees(p.net)}</span></div>
        <p><b>{d.amountInWords}</b></p>{p.note && <p>Note: {p.note}</p>}
        <footer><span className="sign">Employee</span><span className="sign">For the school</span></footer>
      </article></div>
    </Printed>
  );
}

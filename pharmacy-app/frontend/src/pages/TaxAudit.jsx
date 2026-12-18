import { useEffect, useMemo, useState } from 'react';
import api from '../api';

const inr = (n) => '₹' + Number(n || 0).toLocaleString('en-IN', { minimumFractionDigits: 2, maximumFractionDigits: 2 });

function fyOf(d) { return d.getMonth() >= 3 ? d.getFullYear() : d.getFullYear() - 1; }

async function download(url, params, name) {
  const res = await api.get(url, { params, responseType: 'blob' });
  const a = document.createElement('a');
  a.href = URL.createObjectURL(res.data);
  a.download = name;
  a.click();
  URL.revokeObjectURL(a.href);
}

export default function TaxAudit() {
  const now = new Date();
  const [tab, setTab] = useState('check');
  const [fy, setFy] = useState(fyOf(now));
  const [month, setMonth] = useState(now.toISOString().slice(0, 7));
  const [checks, setChecks] = useState([]);
  const [gst, setGst] = useState(null);
  const [itr, setItr] = useState(null);
  const [opening, setOpening] = useState('');
  const [expenses, setExpenses] = useState('');
  const [err, setErr] = useState('');

  const months = useMemo(() => Array.from({ length: 12 }, (_, i) => {
    const d = new Date(fy, 3 + i, 1);
    return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}`;
  }), [fy]);

  useEffect(() => { if (!months.includes(month)) setMonth(months[0]); }, [months]); // eslint-disable-line

  useEffect(() => {
    setErr('');
    api.get('/reports/tax/checks', { params: { month } }).then((r) => setChecks(r.data)).catch(() => setErr('Could not load the checks.'));
    api.get('/reports/tax/gst-summary', { params: { month } }).then((r) => setGst(r.data)).catch(() => setErr('Could not load the GST summary.'));
  }, [month]);
  useEffect(() => { api.get('/reports/tax/itr', { params: { fy } }).then((r) => setItr(r.data)).catch(() => {}); }, [fy]);

  const num = (v) => Number(v || 0);
  const gross = itr ? num(itr.turnover) + num(itr.closingStock) - num(opening) - num(itr.purchases) : 0;
  const net = gross - num(expenses);
  const payable = (v) => (v >= 0 ? inr(v) : `${inr(-v)} credit carried forward`);

  return (
    <>
      <div className="head">
        <div>
          <h1>Tax &amp; audit</h1>
          <p className="import-help">Get your GST returns and year-end figures ready for the CA and the government portal.</p>
        </div>
        <div className="ta-pick">
          <label>Financial year
            <select value={fy} onChange={(e) => setFy(Number(e.target.value))}>
              {[fyOf(now) + 1, fyOf(now), fyOf(now) - 1, fyOf(now) - 2].map((y) => <option key={y} value={y}>{y}-{String(y + 1).slice(2)}</option>)}
            </select>
          </label>
          <label>Month
            <select value={month} onChange={(e) => setMonth(e.target.value)}>
              {months.map((m) => <option key={m} value={m}>{new Date(m + '-01').toLocaleString('en-IN', { month: 'long', year: 'numeric' })}</option>)}
            </select>
          </label>
        </div>
      </div>

      <div className="ta-tabs">
        {[['check', '1. Fix problems'], ['gst', '2. GST returns'], ['itr', '3. Income tax & audit']].map(([k, t]) => (
          <button key={k} className={tab === k ? 'on' : ''} onClick={() => setTab(k)}>{t}</button>
        ))}
      </div>
      {err && <p className="ta-err">{err}</p>}

      {tab === 'check' && (
        <div className="ta-card">
          <h3>Before you file</h3>
          {checks.filter((c) => c.level !== 'ok').length === 0 && <p className="ta-ok">✔ No problems found for this month. You are ready to file.</p>}
          {checks.filter((c) => c.level !== 'ok').map((c, i) => (
            <div key={i} className={'ta-check ' + c.level}>
              <b>{c.level === 'error' ? 'Must fix' : 'Please check'}: {c.title}{c.count > 1 ? ` (${c.count})` : ''}</b>
              <span>{c.detail}</span>
            </div>
          ))}
        </div>
      )}

      {tab === 'gst' && gst && (
        <>
          <div className="ta-card">
            <h3>Tax summary (like GSTR-3B)</h3>
            <table className="ta-table">
              <thead><tr><th>GST rate</th><th>Sales (taxable)</th><th>CGST</th><th>SGST</th><th>IGST</th></tr></thead>
              <tbody>
                {gst.outward.map((r) => <tr key={r.rate}><td>{r.rate}%</td><td>{inr(r.taxable)}</td><td>{inr(r.cgst)}</td><td>{inr(r.sgst)}</td><td>{inr(r.igst)}</td></tr>)}
                <tr className="tot"><td>Tax on sales</td><td>{inr(gst.outTaxable)}</td><td>{inr(gst.outCgst)}</td><td>{inr(gst.outSgst)}</td><td>{inr(gst.outIgst)}</td></tr>
                <tr className="tot"><td>Tax paid on purchases (credit)</td><td>—</td><td>{inr(gst.itcCgst)}</td><td>{inr(gst.itcSgst)}</td><td>{inr(gst.itcIgst)}</td></tr>
                <tr className="pay"><td>To pay the government</td><td>—</td><td>{payable(num(gst.payableCgst))}</td><td>{payable(num(gst.payableSgst))}</td><td>{payable(num(gst.payableIgst))}</td></tr>
              </tbody>
            </table>
            <p className="import-help">{gst.invoices} sales bills, {gst.cancelled} cancelled, {gst.purchaseInvoices} purchase bills this month.</p>
          </div>
          <div className="ta-card">
            <h3>Download for the GST portal</h3>
            <p className="import-help">The GSTR-1 file follows the GST offline-tool format. Open the portal, go to Returns, GSTR-1, Prepare offline, upload this file, check it and file. Tell your CA to verify it first.</p>
            <div className="ta-btns">
              <button className="primary" onClick={() => download('/reports/tax/gstr1.json', { month }, `GSTR1-${month}.json`)}>Download GSTR-1 file (.json)</button>
              <button className="primary" onClick={() => download('/reports/tax/gstr3b.json', { month }, `GSTR3B-${month}.json`)}>Download GSTR-3B file (.json)</button>
            </div>
            <p className="import-help">Bills made with a customer GSTIN go to the B2B section. All other bills go to B2C small. Cancelled bills are counted in the documents-issued table.</p>
          </div>
          <div className="ta-card">
            <h3>Filing dates</h3>
            <ul className="ta-list">
              <li>GSTR-1 (sales): by the 11th of next month</li>
              <li>GSTR-3B (tax payment): by the 20th of next month</li>
              <li>If you chose the quarterly scheme (QRMP, turnover up to ₹5 crore), GSTR-1 is due by the 13th after each quarter, and tax is paid monthly with the PMT-06 challan by the 25th</li>
              <li>Match your purchase bills with GSTR-2B on the portal before claiming credit</li>
            </ul>
          </div>
        </>
      )}

      {tab === 'itr' && itr && (
        <>
          <div className="ta-card">
            <h3>Year figures, FY {fy}-{String(fy + 1).slice(2)}</h3>
            <div className="ta-kpis">
              <div><span>Turnover (sales)</span><b>{inr(itr.turnover)}</b></div>
              <div><span>Purchases</span><b>{inr(itr.purchases)}</b></div>
              <div><span>Closing stock (at cost)</span><b>{inr(itr.closingStock)}</b></div>
              <div><span>Cash share of sales</span><b>{itr.cashSharePercent}%</b></div>
            </div>
            <div className="ta-form">
              <label>Opening stock on 1 April (₹)
                <input type="number" min="0" value={opening} onChange={(e) => setOpening(e.target.value)} placeholder="Closing stock of last year" />
              </label>
              <label>Expenses for the year (₹)
                <input type="number" min="0" value={expenses} onChange={(e) => setExpenses(e.target.value)} placeholder="Rent, salary, electricity…" />
              </label>
            </div>
            <div className="ta-kpis">
              <div><span>Gross profit</span><b>{inr(gross)}</b></div>
              <div><span>Net profit before tax</span><b>{inr(net)}</b></div>
            </div>
          </div>
          <div className="ta-card">
            <h3>Is a tax audit needed?</h3>
            <p className={itr.taxAuditLikely ? 'ta-warn' : 'ta-ok'}>{itr.taxAuditNote}</p>
            <p className="import-help">{itr.presumptiveNote}{itr.presumptiveProfit > 0 ? ` On this year's sales that deemed profit would be ${inr(itr.presumptiveProfit)}.` : ''}</p>
            <p className="import-help">If an audit is needed, your CA files Form 3CD by 30 September, and the return is due by 31 October. Without an audit the return is due by 31 July. Your CA files it on the income tax portal.</p>
          </div>
          <div className="ta-card">
            <h3>Give this to your CA</h3>
            <p className="import-help">One Excel file with the summary, month-wise GST, sales register and purchase register.</p>
            <button className="primary" onClick={() => download('/reports/tax/pack.xlsx', { fy, openingStock: opening || undefined, expenses: expenses || undefined }, `Tax-audit-pack-FY${fy}-${fy + 1}.xlsx`)}>Download year pack (.xlsx)</button>
          </div>
        </>
      )}
    </>
  );
}

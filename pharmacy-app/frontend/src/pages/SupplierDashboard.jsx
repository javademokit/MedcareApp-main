import { useEffect, useMemo, useState } from 'react';
import api, { errMsg } from '../api';
import { date, money } from '../fmt';
import './SupplierDashboard.css';

const iso = (d) => [d.getFullYear(), String(d.getMonth() + 1).padStart(2, '0'), String(d.getDate()).padStart(2, '0')].join('-');
const shift = (n) => { const d = new Date(); d.setDate(d.getDate() + n); return iso(d); };
const monthStart = (o = 0) => iso(new Date(new Date().getFullYear(), new Date().getMonth() + o, 1));
const monthEnd = (o = 0) => iso(new Date(new Date().getFullYear(), new Date().getMonth() + o + 1, 0));
const PRESETS = [
  ['Last 30 days', () => [shift(-29), shift(0)]],
  ['This month', () => [monthStart(), shift(0)]],
  ['Last month', () => [monthStart(-1), monthEnd(-1)]],
  ['Last 3 months', () => [shift(-89), shift(0)]],
  ['This year', () => [iso(new Date(new Date().getFullYear(), 0, 1)), shift(0)]],
];
const TABS = ['Overview', 'Purchases', 'Sales', 'Stock', 'Payments'];
const num = (v) => Number(v || 0).toLocaleString('en-IN');

function Trend({ trend }) {
  const step = trend.length > 45 ? 7 : 1;
  const data = [];
  for (let i = 0; i < trend.length; i += step) {
    const s = trend.slice(i, i + step);
    data.push({ label: date(s[0].date).slice(0, 6), p: s.reduce((a, d) => a + Number(d.purchases), 0), s: s.reduce((a, d) => a + Number(d.sales), 0) });
  }
  const W = 620, H = 210, P = { l: 52, r: 10, t: 10, b: 26 };
  const max = Math.max(1, ...data.map((d) => Math.max(d.p, d.s)));
  const slot = (W - P.l - P.r) / data.length;
  const bw = Math.max(2, Math.min(14, slot / 2.4));
  const y = (v) => P.t + (H - P.t - P.b) * (1 - v / max);
  const every = Math.ceil(data.length / 8);
  return (
    <>
      <div className="sdb-legend"><span style={{ '--c': '#2f6fdb' }}>Bought</span><span style={{ '--c': '#0f8a66' }}>Sold (excl. GST)</span></div>
      <svg viewBox={`0 0 ${W} ${H}`} style={{ width: '100%', height: 'auto' }} role="img" aria-label="Purchases and sales over time">
        {[0, 0.5, 1].map((f) => (
          <g key={f}><line x1={P.l} x2={W - P.r} y1={y(max * f)} y2={y(max * f)} stroke="#e6ece6" />
            <text x={P.l - 6} y={y(max * f) + 3} textAnchor="end" fontSize="10" fill="#6b7a72">{Math.round(max * f).toLocaleString('en-IN')}</text></g>
        ))}
        {data.map((d, i) => {
          const cx = P.l + slot * i + slot / 2;
          return (
            <g key={i}>
              <rect x={cx - bw - 1} y={y(d.p)} width={bw} height={Math.max(0, H - P.b - y(d.p))} rx="2" fill="#2f6fdb"><title>{`${d.label} bought ${money(d.p)}`}</title></rect>
              <rect x={cx + 1} y={y(d.s)} width={bw} height={Math.max(0, H - P.b - y(d.s))} rx="2" fill="#0f8a66"><title>{`${d.label} sold ${money(d.s)}`}</title></rect>
              {i % every === 0 && <text x={cx} y={H - 8} textAnchor="middle" fontSize="10" fill="#6b7a72">{d.label}</text>}
            </g>
          );
        })}
      </svg>
    </>
  );
}

export default function SupplierDashboard() {
  const [suppliers, setSuppliers] = useState([]);
  const [summary, setSummary] = useState({});
  const [summaryReady, setSummaryReady] = useState(false);
  const [q, setQ] = useState('');
  const [selected, setSelected] = useState('');
  const [preset, setPreset] = useState(0);
  const [[from, to], setRange] = useState(PRESETS[0][1]());
  const [detail, setDetail] = useState(null);
  const [tab, setTab] = useState('Overview');
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState('');

  useEffect(() => {
    api.get('/suppliers').then((r) => setSuppliers(r.data || [])).catch((e) => setError(errMsg(e)));
  }, []);
  useEffect(() => {
    api.get('/supplier-dashboard', { params: { from, to } })
      .then((r) => { const m = {}; (r.data.suppliers || []).forEach((s) => { m[s.supplierId] = s; }); setSummary(m); setSummaryReady(true); }).catch(() => setSummaryReady(true));
  }, [from, to]);

  const list = useMemo(() => {
    const t = q.trim().toLowerCase();
    return suppliers.filter((s) => !t || s.name.toLowerCase().includes(t))
      .sort((a, b) => Number(summary[b.id]?.purchased || 0) - Number(summary[a.id]?.purchased || 0) || a.name.localeCompare(b.name));
  }, [suppliers, summary, q]);

  useEffect(() => { if (!selected && summaryReady && list.length) setSelected(list[0].id); }, [list, selected, summaryReady]);
  useEffect(() => {
    if (!selected) return undefined;
    let live = true;
    setLoading(true); setError('');
    api.get(`/supplier-dashboard/${selected}`, { params: { from, to } })
      .then((r) => { if (live) setDetail(r.data); }).catch((e) => { if (live) setError(errMsg(e)); })
      .finally(() => { if (live) setLoading(false); });
    return () => { live = false; };
  }, [selected, from, to]);

  const k = detail?.kpis;
  const maxSold = Math.max(1, ...(detail?.sold || []).map((s) => Number(s.sales)));
  const dueSoon = (detail?.stock || []).filter((s) => s.daysToExpiry >= 0 && s.daysToExpiry <= 90).length;
  const expired = (detail?.stock || []).filter((s) => s.daysToExpiry < 0).length;

  return (
    <div className="sdb">
      <aside className="sdb-rail" aria-label="Suppliers">
        <input placeholder="Search supplier" value={q} onChange={(e) => setQ(e.target.value)} />
        <div className="sdb-list">
          {list.map((s) => (
            <button key={s.id} type="button" className={`sdb-sup${selected === s.id ? ' on' : ''}${s.active === false ? ' off' : ''}`} onClick={() => { setSelected(s.id); setTab('Overview'); }}>
              <strong>{s.name}</strong>
              <small>{summary[s.id] ? `Bought ${money(summary[s.id].purchased)}` : 'No purchases in range'}{s.active === false ? ' · inactive' : ''}</small>
            </button>
          ))}
          {list.length === 0 && <div className="muted">No suppliers found.</div>}
        </div>
      </aside>

      <div className="sdb-main">
        {error && <div className="err">{error}</div>}
        <section className="sdb-top">
          <div className="sdb-title">
            <h2>{detail?.supplier?.name || 'Choose a supplier'}</h2>
            {detail && <div className="meta">
              {detail.supplier.phone && <span>{detail.supplier.phone}</span>}
              {detail.supplier.gstin && <span>GSTIN {detail.supplier.gstin}</span>}
              {detail.supplier.drugLicenceNo && <span>DL {detail.supplier.drugLicenceNo}</span>}
              {detail.supplier.address && <span className="sdb-addr" title={detail.supplier.address}>{detail.supplier.address}</span>}
            </div>}
          </div>
          <div className="sdb-range">
            {PRESETS.map(([label, fn], i) => <button key={label} type="button" className={`chip${preset === i ? ' on' : ''}`} onClick={() => { setPreset(i); setRange(fn()); }}>{label}</button>)}
            <label>From<input type="date" value={from} max={to} onChange={(e) => { setPreset(-1); setRange([e.target.value, to]); }} /></label>
            <label>To<input type="date" value={to} min={from} onChange={(e) => { setPreset(-1); setRange([from, e.target.value]); }} /></label>
          </div>
        </section>

        {k && (
          <div className="sdb-kpis" style={{ opacity: loading ? 0.55 : 1 }}>
            <div className="sdb-kpi blue"><span>Purchased</span><strong>{money(k.purchased)}</strong><small>{k.invoices} invoices{Number(k.returns) > 0 ? `, returned ${money(k.returns)}` : ''}</small></div>
            <div className="sdb-kpi warn"><span>You owe (all time)</span><strong>{money(k.outstanding)}</strong><small>{Number(k.overdue) > 0 ? `${money(k.overdue)} overdue` : 'Nothing overdue'}</small></div>
            <div className="sdb-kpi"><span>Sold</span><strong>{money(k.salesExGst)}</strong><small>{num(k.unitsSold)} units in {k.bills} bills</small></div>
            <div className="sdb-kpi purple"><span>Profit</span><strong className={Number(k.profit) < 0 ? 'neg' : ''}>{money(k.profit)}</strong><small>{k.marginPercent}% margin</small></div>
            <div className="sdb-kpi teal"><span>Stock on hand</span><strong>{money(k.stockValue)}</strong><small>{num(k.stockUnits)} units, {k.stockBatches} batches</small></div>
          </div>
        )}

        {detail && (
          <>
            <div className="tabs">{TABS.map((t) => <button key={t} className={tab === t ? 'on' : ''} onClick={() => setTab(t)}>{t}</button>)}</div>
            {tab === 'Overview' && (
              <>
                {(Number(k.overdue) > 0 || Number(k.expiredValue) > 0 || Number(k.nearExpiryValue) > 0) && (
                  <div>
                    {Number(k.overdue) > 0 && <div className="sdb-alert bad">{money(k.overdue)} to this supplier is overdue. Open Payments or Purchases to see which invoices.</div>}
                    {Number(k.expiredValue) > 0 && <div className="sdb-alert bad">{expired} batches worth {money(k.expiredValue)} have expired. Consider a purchase return.</div>}
                    {Number(k.nearExpiryValue) > 0 && <div className="sdb-alert">{dueSoon} batches worth {money(k.nearExpiryValue)} expire within 90 days.</div>}
                  </div>
                )}
                <div className="sdb-two">
                  <section className="sdb-card"><h3>Bought and sold over time</h3><Trend trend={detail.trend} /></section>
                  <section className="sdb-card"><h3>Best sellers from this supplier</h3>
                    <ul className="sdb-top5">
                      {detail.sold.slice(0, 6).map((s) => (
                        <li key={s.name}><span>{s.name}</span><strong>{money(s.sales)}</strong>
                          <div className="bar"><i style={{ width: `${(Number(s.sales) / maxSold) * 100}%` }} /></div></li>
                      ))}
                      {detail.sold.length === 0 && <li className="muted">No sales of this supplier's medicines in this period.</li>}
                    </ul>
                  </section>
                </div>
              </>
            )}
            {tab === 'Purchases' && (
              <table className="tbl"><thead><tr><th>Invoice</th><th>Date</th><th>Items</th><th>Total</th><th>Paid</th><th>Balance</th><th>Due</th><th>Status</th></tr></thead>
                <tbody>
                  {detail.purchases.map((p) => (
                    <tr key={p.id}><td><strong>{p.invoiceNo}</strong></td><td>{date(p.date)}</td><td>{p.items}</td><td>{money(p.total)}</td><td>{money(p.paid)}</td><td><strong>{money(p.balance)}</strong></td><td>{date(p.dueDate)}</td><td><span className={`sdb-pill ${p.status}`}>{p.status}</span></td></tr>
                  ))}
                  {detail.purchases.length === 0 && <tr><td colSpan={8} className="muted">No purchases in this period.</td></tr>}
                </tbody></table>
            )}
            {tab === 'Sales' && (
              <table className="tbl"><thead><tr><th>Medicine</th><th>Units sold</th><th>Sales (excl. GST)</th><th>Profit</th><th>Still in stock</th></tr></thead>
                <tbody>
                  {detail.sold.map((s) => (
                    <tr key={s.name}><td><strong>{s.name}</strong></td><td>{num(s.units)}</td><td>{money(s.sales)}</td><td style={{ color: Number(s.profit) < 0 ? '#c0392b' : undefined }}>{money(s.profit)}</td><td>{num(s.stockLeft)}</td></tr>
                  ))}
                  {detail.sold.length === 0 && <tr><td colSpan={5} className="muted">No sales in this period.</td></tr>}
                </tbody></table>
            )}
            {tab === 'Stock' && (
              <table className="tbl"><thead><tr><th>Medicine</th><th>Batch</th><th>Expiry</th><th>Units</th><th>Cost per unit</th><th>Value</th><th>MRP</th></tr></thead>
                <tbody>
                  {detail.stock.map((s, i) => (
                    <tr key={i}><td><strong>{s.medicine}</strong></td><td>{s.batchNo}</td>
                      <td>{date(s.expiry)} {s.daysToExpiry < 0 ? <span className="sdb-pill expired">Expired</span> : s.daysToExpiry <= 90 ? <span className="sdb-pill soon">{s.daysToExpiry} days</span> : null}</td>
                      <td>{num(s.qty)}</td><td>{s.unitCost == null ? '' : money(s.unitCost)}</td><td>{money(s.value)}</td><td>{money(s.mrp)}</td></tr>
                  ))}
                  {detail.stock.length === 0 && <tr><td colSpan={7} className="muted">No stock from this supplier on the shelf.</td></tr>}
                </tbody></table>
            )}
            {tab === 'Payments' && (
              <>
                <p className="muted">Paid in this period: {money(detail.payments.reduce((a, p) => a + Number(p.amount), 0))}. Total still owed: {money(k.outstanding)}.</p>
                <table className="tbl"><thead><tr><th>Date</th><th>Amount</th><th>Mode</th><th>Reference</th></tr></thead>
                  <tbody>
                    {detail.payments.map((p, i) => <tr key={i}><td>{date(p.date)}</td><td><strong>{money(p.amount)}</strong></td><td>{p.mode}</td><td>{p.reference}</td></tr>)}
                    {detail.payments.length === 0 && <tr><td colSpan={4} className="muted">No payments in this period.</td></tr>}
                  </tbody></table>
              </>
            )}
          </>
        )}
        {!detail && !error && <div className="sdb-empty">Choose a supplier on the left.</div>}
      </div>
    </div>
  );
}

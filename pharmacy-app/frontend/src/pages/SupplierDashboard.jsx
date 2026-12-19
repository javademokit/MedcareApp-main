import { useEffect, useMemo, useState } from 'react';
import api, { errMsg } from '../api';
import { date, money } from '../fmt';
import { Empty } from '../components/ui';
import './SupplierDashboard.css';

const iso = (d) => [d.getFullYear(), String(d.getMonth() + 1).padStart(2, '0'), String(d.getDate()).padStart(2, '0')].join('-');
const shift = (n) => { const d = new Date(); d.setDate(d.getDate() + n); return iso(d); };
const monthStart = (offset = 0) => iso(new Date(new Date().getFullYear(), new Date().getMonth() + offset, 1));
const monthEnd = (offset = 0) => iso(new Date(new Date().getFullYear(), new Date().getMonth() + offset + 1, 0));
const PRESETS = [
  ['Today', () => [shift(0), shift(0)]],
  ['Yesterday', () => [shift(-1), shift(-1)]],
  ['Last 7 days', () => [shift(-6), shift(0)]],
  ['Last 30 days', () => [shift(-29), shift(0)]],
  ['This month', () => [monthStart(), shift(0)]],
  ['Last month', () => [monthStart(-1), monthEnd(-1)]],
  ['This year', () => [iso(new Date(new Date().getFullYear(), 0, 1)), shift(0)]],
];
const COLORS = ['#0f8a66', '#2f6fdb', '#d9822b', '#8a4fd6', '#d1457a', '#1f9bb3', '#7a8f1d', '#c0392b'];
const num = (v) => Number(v || 0).toLocaleString('en-IN');

function bucketTrend(trend) {
  if (trend.length <= 45) return trend.map((d) => ({ label: date(d.date).slice(0, 6), sales: Number(d.sales), profit: Number(d.profit) }));
  const out = [];
  for (let i = 0; i < trend.length; i += 7) {
    const slice = trend.slice(i, i + 7);
    out.push({
      label: date(slice[0].date).slice(0, 6),
      sales: slice.reduce((s, d) => s + Number(d.sales), 0),
      profit: slice.reduce((s, d) => s + Number(d.profit), 0),
    });
  }
  return out;
}

function TrendChart({ trend }) {
  const data = bucketTrend(trend);
  const W = 640, H = 220, P = { l: 48, r: 12, t: 12, b: 28 };
  const max = Math.max(1, ...data.map((d) => Math.max(d.sales, d.profit)));
  const min = Math.min(0, ...data.map((d) => d.profit));
  const span = max - min || 1;
  const x = (i) => P.l + (data.length < 2 ? (W - P.l - P.r) / 2 : (i * (W - P.l - P.r)) / (data.length - 1));
  const y = (v) => P.t + (H - P.t - P.b) * (1 - (v - min) / span);
  const line = (key) => data.map((d, i) => `${i ? 'L' : 'M'}${x(i).toFixed(1)},${y(d[key]).toFixed(1)}`).join(' ');
  const ticks = [0, 0.25, 0.5, 0.75, 1].map((t) => min + span * t);
  const step = Math.max(1, Math.ceil(data.length / 8));
  return (
    <svg viewBox={`0 0 ${W} ${H}`} className="sd-trend" role="img" aria-label="Sales and profit over time">
      {ticks.map((t) => (
        <g key={t}>
          <line x1={P.l} x2={W - P.r} y1={y(t)} y2={y(t)} className="sd-grid" />
          <text x={P.l - 6} y={y(t) + 4} textAnchor="end" className="sd-axis">{t >= 1000 ? `${(t / 1000).toFixed(t >= 10000 ? 0 : 1)}k` : Math.round(t)}</text>
        </g>
      ))}
      <path d={`${line('sales')} L${x(data.length - 1)},${y(min)} L${x(0)},${y(min)} Z`} className="sd-area-sales" />
      <path d={line('sales')} className="sd-line-sales" />
      <path d={line('profit')} className="sd-line-profit" />
      {data.map((d, i) => (
        <g key={i}>
          <circle cx={x(i)} cy={y(d.profit)} r="3" className="sd-dot-profit"><title>{`${d.label}: profit ${money(d.profit)} · sales ${money(d.sales)}`}</title></circle>
          {i % step === 0 && <text x={x(i)} y={H - 8} textAnchor="middle" className="sd-axis">{d.label}</text>}
        </g>
      ))}
    </svg>
  );
}

function SupplierCard({ row, color, share, open, onToggle }) {
  const negative = Number(row.profit) < 0;
  return (
    <article className="sd-card" style={{ '--accent': color }}>
      <header>
        <span className="sd-avatar">{(row.name || '?').slice(0, 1).toUpperCase()}</span>
        <div>
          <h3>{row.name}</h3>
          <small>{row.purchaseInvoices} purchase invoice{row.purchaseInvoices === 1 ? '' : 's'} · {money(row.purchased)} bought</small>
        </div>
        <span className={`sd-pill${negative ? ' neg' : ''}`}>{row.marginPercent}% margin</span>
      </header>
      <div className="sd-profit">
        <span>Total profit</span>
        <strong className={negative ? 'neg' : ''}>{money(row.profit)}</strong>
      </div>
      <div className="sd-share" title={`${share.toFixed(1)}% of total profit`}><i style={{ width: `${Math.max(2, Math.min(100, share))}%` }} /></div>
      <dl className="sd-metrics">
        <div><dt>Total sales</dt><dd>{money(row.salesExGst)}</dd></div>
        <div><dt>Cost price</dt><dd>{money(row.cost)}</dd></div>
        <div><dt>Medicines sold</dt><dd>{num(row.medicinesSold)}</dd></div>
        <div><dt>Units sold</dt><dd>{num(row.unitsSold)}</dd></div>
        <div><dt>Medicines bought</dt><dd>{num(row.medicinesPurchased)}</dd></div>
        <div><dt>Bills</dt><dd>{num(row.bills)}</dd></div>
      </dl>
      {row.topMedicines?.length > 0 && (
        <>
          <button type="button" className="sd-more" onClick={onToggle} aria-expanded={open}>{open ? 'Hide' : 'Show'} top medicines</button>
          {open && (
            <ul className="sd-top">
              {row.topMedicines.map((m) => (
                <li key={m.name}><span>{m.name}</span><em>{num(m.units)} units</em><b>{money(m.profit)}</b></li>
              ))}
            </ul>
          )}
        </>
      )}
    </article>
  );
}

export default function SupplierDashboard() {
  const [range, setRange] = useState(() => ({ from: shift(-29), to: shift(0) }));
  const [data, setData] = useState(null);
  const [error, setError] = useState('');
  const [loading, setLoading] = useState(true);
  const [sort, setSort] = useState('profit');
  const [view, setView] = useState('cards');
  const [openId, setOpenId] = useState('');

  useEffect(() => {
    let live = true;
    setLoading(true);
    api.get('/supplier-dashboard', { params: range })
      .then(({ data: body }) => { if (live) { setData(body); setError(''); } })
      .catch((e) => { if (live) setError(errMsg(e)); })
      .finally(() => { if (live) setLoading(false); });
    return () => { live = false; };
  }, [range]);

  const suppliers = useMemo(() => {
    const list = [...(data?.suppliers || [])];
    const key = { profit: 'profit', sales: 'salesExGst', medicines: 'medicinesSold', margin: 'marginPercent' }[sort];
    return list.sort((a, b) => Number(b[key]) - Number(a[key]));
  }, [data, sort]);

  const today = iso(new Date());
  const pickFrom = (v) => v && setRange((r) => ({ from: v, to: v > r.to ? v : r.to }));
  const pickTo = (v) => v && setRange((r) => ({ from: v < r.from ? v : r.from, to: v }));
  const pickMonth = (v) => {
    if (!v) return;
    const [y, m] = v.split('-').map(Number);
    const end = new Date(y, m, 0);
    setRange({ from: `${v}-01`, to: iso(end) > today ? today : iso(end) });
  };
  const t = data?.totals;
  const maxProfit = Math.max(1, ...suppliers.map((s) => Math.abs(Number(s.profit))));
  const totalProfit = Number(t?.profit || 0);
  const rangeLabel = range.from === range.to ? date(range.from) : `${date(range.from)} – ${date(range.to)}`;
  const active = (label) => PRESETS.find(([l]) => l === label)[1]().join() === `${range.from},${range.to}`;

  return (
    <div className="sd">
      <div className="head">
        <div>
          <h1>Supplier Dashboard</h1>
          <p className="import-help">Sales, cost and profit for every supplier. Profit = sales excluding GST − purchase cost of the medicines sold.</p>
        </div>
      </div>

      <section className="sd-filters" aria-label="Date range">
        <div className="sd-presets">
          {PRESETS.map(([label, make]) => (
            <button key={label} type="button" className={active(label) ? 'on' : ''} onClick={() => { const [from, to] = make(); setRange({ from, to }); }}>{label}</button>
          ))}
        </div>
        <div className="sd-dates">
          <label>From <input type="date" value={range.from} max={today} onChange={(e) => pickFrom(e.target.value)} /></label>
          <label>To <input type="date" value={range.to} max={today} onChange={(e) => pickTo(e.target.value)} /></label>
          <label>Month <input type="month" value={range.from.slice(0, 7)} max={today.slice(0, 7)} onChange={(e) => pickMonth(e.target.value)} /></label>
        </div>
      </section>

      {error && <div className="alert err">{error}</div>}
      {loading && !data && <div className="empty">Loading supplier dashboard...</div>}

      {data && (
        <>
          <div className={`sd-kpis${loading ? ' busy' : ''}`}>
            <div className="sd-kpi k1"><span>Total sales</span><strong>{money(t.salesExGst)}</strong><small>{rangeLabel} · excl. GST</small></div>
            <div className="sd-kpi k2"><span>Total profit</span><strong className={totalProfit < 0 ? 'neg' : ''}>{money(t.profit)}</strong><small>{t.marginPercent}% margin</small></div>
            <div className="sd-kpi k3"><span>Cost of medicines sold</span><strong>{money(t.cost)}</strong><small>Purchase cost of what was sold</small></div>
            <div className="sd-kpi k4"><span>Medicines sold</span><strong>{num(t.medicinesSold)}</strong><small>{num(t.unitsSold)} units · {num(t.bills)} bills</small></div>
            <div className="sd-kpi k5"><span>Suppliers</span><strong>{num(t.activeSuppliers)}</strong><small>{money(t.purchased)} bought · {num(t.purchaseInvoices)} invoices</small></div>
          </div>

          {t.linesWithoutCost > 0 && (
            <div className="alert warn" role="status">{t.linesWithoutCost} sold line{t.linesWithoutCost === 1 ? '' : 's'} had no purchase cost on record, so their profit is counted as full sales value.</div>
          )}

          {suppliers.length === 0 ? <Empty>No sales or purchases found for these dates.</Empty> : (
            <>
              <div className="sd-charts">
                <section className="panel sd-panel">
                  <h2>Profit by supplier</h2>
                  <ul className="sd-bars">
                    {suppliers.slice(0, 8).map((s, i) => (
                      <li key={s.supplierId}>
                        <span className="nm">{s.name}</span>
                        <div className="bar"><i style={{ width: `${Math.max(2, (Math.abs(Number(s.profit)) / maxProfit) * 100)}%`, background: Number(s.profit) < 0 ? '#c0392b' : COLORS[i % COLORS.length] }} /></div>
                        <b>{money(s.profit)}</b>
                      </li>
                    ))}
                  </ul>
                </section>
                <section className="panel sd-panel">
                  <h2>Sales and profit over time</h2>
                  <div className="sd-legend"><span className="s">Sales</span><span className="p">Profit</span></div>
                  <TrendChart trend={data.trend} />
                </section>
              </div>

              <div className="sd-toolbar">
                <h2>All suppliers <small>({suppliers.length})</small></h2>
                <div className="sd-tools">
                  <label>Sort by
                    <select value={sort} onChange={(e) => setSort(e.target.value)}>
                      <option value="profit">Profit</option>
                      <option value="sales">Sales</option>
                      <option value="medicines">Medicines sold</option>
                      <option value="margin">Margin %</option>
                    </select>
                  </label>
                  <div className="sd-seg" role="group" aria-label="View">
                    <button type="button" className={view === 'cards' ? 'on' : ''} onClick={() => setView('cards')}>Cards</button>
                    <button type="button" className={view === 'table' ? 'on' : ''} onClick={() => setView('table')}>Table</button>
                  </div>
                </div>
              </div>

              {view === 'cards' ? (
                <div className="sd-grid">
                  {suppliers.map((s, i) => (
                    <SupplierCard key={s.supplierId} row={s} color={COLORS[i % COLORS.length]}
                      share={totalProfit > 0 ? (Number(s.profit) / totalProfit) * 100 : 0}
                      open={openId === s.supplierId} onToggle={() => setOpenId(openId === s.supplierId ? '' : s.supplierId)} />
                  ))}
                </div>
              ) : (
                <div className="scroll">
                  <table className="tbl">
                    <thead><tr><th>Supplier</th><th className="num">Total sales</th><th className="num">Cost price</th><th className="num">Total profit</th><th className="num">Margin</th><th className="num">Medicines sold</th><th className="num">Units sold</th><th className="num">Medicines bought</th><th className="num">Purchased</th></tr></thead>
                    <tbody>
                      {suppliers.map((s) => (
                        <tr key={s.supplierId}>
                          <td>{s.name}</td><td className="num">{money(s.salesExGst)}</td><td className="num">{money(s.cost)}</td>
                          <td className="num"><b>{money(s.profit)}</b></td><td className="num">{s.marginPercent}%</td>
                          <td className="num">{num(s.medicinesSold)}</td><td className="num">{num(s.unitsSold)}</td>
                          <td className="num">{num(s.medicinesPurchased)}</td><td className="num">{money(s.purchased)}</td>
                        </tr>
                      ))}
                      <tr className="sd-total"><td>Total</td><td className="num">{money(t.salesExGst)}</td><td className="num">{money(t.cost)}</td>
                        <td className="num">{money(t.profit)}</td><td className="num">{t.marginPercent}%</td><td className="num">{num(t.medicinesSold)}</td>
                        <td className="num">{num(t.unitsSold)}</td><td className="num">—</td><td className="num">{money(t.purchased)}</td></tr>
                    </tbody>
                  </table>
                </div>
              )}
            </>
          )}
        </>
      )}
    </div>
  );
}

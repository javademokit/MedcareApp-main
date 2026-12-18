import { date, money } from '../fmt';
import { Empty } from './ui';

const donutGradient = (segments) => {
  const total = segments.reduce((sum, segment) => sum + Number(segment.value || 0), 0);
  if (!total) return 'conic-gradient(#edf3f2 0deg 360deg)';
  let position = 0;
  const stops = segments.filter((segment) => Number(segment.value) > 0).map((segment) => {
    const start = position;
    position += (segment.value / total) * 100;
    return `${segment.color} ${start}% ${position}%`;
  });
  return `conic-gradient(${stops.join(', ')})`;
};

function Donut({ segments, center, label }) {
  return (
    <div className="dashboard-donut" style={{ background: donutGradient(segments) }} role="img" aria-label={label}>
      <div className="dashboard-donut-center">{center}</div>
    </div>
  );
}

export default function DashboardOverview({ model, onRefresh, refreshing, dataError, smsDays = [] }) {
  const smsToday = smsDays[smsDays.length - 1] || { sent: 0, failed: 0 };
  const smsMax = Math.max(1, ...smsDays.map((d) => d.sent + d.failed));
  const data = model || {};
  const today = new Date();
  const salesTrend = data.salesTrend || [];
  const maxSales = Math.max(1, ...salesTrend.map((day) => Number(day.sales || 0)));
  const chartTop = 28;
  const chartBottom = 178;
  const chartPoints = salesTrend.map((day, index) => ({
    ...day,
    x: salesTrend.length < 2 ? 294 : 48 + ((index * 492) / (salesTrend.length - 1)),
    y: chartBottom - ((Number(day.sales || 0) / maxSales) * (chartBottom - chartTop)),
  }));
  const chartPointList = chartPoints.map(({ x, y }) => `${x},${y}`).join(' ');
  const inventory = data.inventory || [];
  const payments = data.payments || [];
  const kpis = data.kpis || [];

  return (
    <div className="demo-dashboard">
      <div className="dashboard-title-row">
        <h1>Dashboard</h1>
        <div className="dashboard-title-actions">
          <span>{today.toLocaleDateString('en-IN', { day: '2-digit', month: 'short', year: 'numeric' })}</span>
          <button className="btn ghost sm" type="button" onClick={onRefresh} disabled={refreshing}>
            {refreshing ? 'Refreshing...' : 'Refresh'}
          </button>
        </div>
      </div>
      {dataError && <div className="alert err dashboard-data-error">{dataError}</div>}

      <section className="dashboard-kpis" aria-label="Business summary">
        {kpis.map((item) => (
          <article className={`dashboard-kpi ${item.tone}`} key={item.label}>
            <span className="dashboard-kpi-icon" aria-hidden="true">{item.icon}</span>
            <div className="dashboard-kpi-content">
              <span>{item.label}</span>
              <strong>{item.value}</strong>
              <small>{item.change}</small>
            </div>
          </article>
        ))}
        <article className="dashboard-kpi sms-kpi" key="sms-today">
          <span className="dashboard-kpi-icon" aria-hidden="true">&#9993;</span>
          <div className="dashboard-kpi-content">
            <span>SMS sent today</span>
            <strong>{smsToday.sent}</strong>
            <small>{smsToday.failed ? `${smsToday.failed} not delivered` : 'Bill SMS to customers'}</small>
          </div>
        </article>
      </section>

      <section className="dashboard-panel sms-panel" aria-label="SMS sent each day">
        <div className="dashboard-panel-heading">
          <div><h2>SMS sent to customers</h2><span>Last 7 days, one message per bill</span></div>
          <b className="sms-total">{smsDays.reduce((sum, d) => sum + d.sent, 0)} total</b>
        </div>
        <div className="sms-bars">
          {smsDays.map((d) => (
            <div className="sms-day" key={d.date} title={`${d.sent} sent${d.failed ? `, ${d.failed} not delivered` : ''}`}>
              <span className="sms-num">{d.sent}</span>
              <div className="sms-track"><div className="sms-fill" style={{ height: `${Math.max(d.sent ? 8 : 0, (d.sent / smsMax) * 100)}%` }} />{d.failed > 0 && <div className="sms-fail" style={{ height: `${Math.max(8, (d.failed / smsMax) * 100)}%` }} />}</div>
              <small>{new Date(`${d.date}T00:00:00`).toLocaleDateString('en-IN', { weekday: 'short', day: 'numeric' })}</small>
            </div>
          ))}
        </div>
      </section>

      <div className="dashboard-panels dashboard-primary-panels">
        <section className="dashboard-panel">
          <div className="dashboard-panel-heading">
            <div><h2>Sales Overview</h2><span>{data.salesSubtitle || 'Last 7 days'}</span></div>
            <span className="dashboard-period">This week</span>
          </div>
          {salesTrend.length ? (
            <div className="dashboard-line-chart">
              <svg viewBox="0 0 600 220" role="img" aria-label="Sales trend for the last seven days">
                <defs>
                  <linearGradient id="sales-area-fill" x1="0" x2="0" y1="0" y2="1">
                    <stop offset="0%" stopColor="#0f8a66" stopOpacity=".24" />
                    <stop offset="100%" stopColor="#0f8a66" stopOpacity=".02" />
                  </linearGradient>
                </defs>
                {[28, 65, 103, 140, 178].map((y) => (
                  <line className="dashboard-chart-gridline" key={y} x1="42" y1={y} x2="570" y2={y} />
                ))}
                {chartPoints.length > 1 && <>
                  <polygon points={`48,178 ${chartPointList} 540,178`} fill="url(#sales-area-fill)" />
                  <polyline points={chartPointList} fill="none" stroke="#0f8a66" strokeWidth="3" strokeLinejoin="round" strokeLinecap="round" />
                </>}
                {chartPoints.map((point) => (
                  <g key={point.date}>
                    <circle cx={point.x} cy={point.y} r="4" fill="#fff" stroke="#0f8a66" strokeWidth="2" />
                    <title>{`${date(point.date)} · ${money(point.sales)}`}</title>
                    <text className="dashboard-chart-date" x={point.x} y="202" textAnchor="middle">
                      {new Date(`${point.date}T12:00:00`).toLocaleDateString('en-IN', { day: 'numeric', month: 'short' })}
                    </text>
                  </g>
                ))}
              </svg>
            </div>
          ) : <Empty>No sales recorded yet.</Empty>}
          <div className="dashboard-chart-total"><span>{data.salesTotalLabel || 'Sales this week'}</span><strong>{money(data.salesTotal || 0)}</strong></div>
        </section>

        <section className="dashboard-panel">
          <div className="dashboard-panel-heading">
            <div><h2>Top Selling Medicines</h2><span>Recent completed bills</span></div>
            <span className="dashboard-period">Recent</span>
          </div>
          {data.topMedicines?.length ? (
            <div className="scroll">
              <table className="tbl dashboard-demo-table">
                <thead><tr><th>Medicine</th><th className="num">Sales</th></tr></thead>
                <tbody>{data.topMedicines.map((item) => (
                  <tr key={item.id || item.name}><td>{item.name}</td><td className="num">{money(item.sales)}</td></tr>
                ))}</tbody>
              </table>
            </div>
          ) : <Empty>No completed sales found.</Empty>}
        </section>

        <section className="dashboard-panel">
          <div className="dashboard-panel-heading">
            <div><h2>Stock Summary</h2><span>Current branch</span></div>
          </div>
          <div className="dashboard-donut-layout">
            <Donut
              segments={inventory}
              center={<><strong>{Number(data.inventoryTotal || 0).toLocaleString('en-IN')}</strong><span>items</span></>}
              label={`Current stock summary for ${data.inventoryTotal || 0} medicine items`}
            />
            <ul className="dashboard-donut-legend">
              {inventory.map((item) => (
                <li key={item.label}>
                  <span><i style={{ background: item.color }} />{item.label}</span>
                  <strong>{Number(item.value || 0).toLocaleString('en-IN')}</strong>
                </li>
              ))}
            </ul>
          </div>
        </section>
      </div>

      <div className="dashboard-panels dashboard-secondary-panels">
        <section className="dashboard-panel">
          <div className="dashboard-panel-heading">
            <div><h2>Expiry Alerts</h2><span>Upcoming batches</span></div>
            <span className="dashboard-count">{data.expiryAlerts?.length || 0} alerts</span>
          </div>
          {data.expiryAlerts?.length ? (
            <div className="scroll">
              <table className="tbl dashboard-demo-table">
                <thead><tr><th>Medicine / batch</th><th>Expiry</th><th className="num">Units</th></tr></thead>
                <tbody>{data.expiryAlerts.map((item) => (
                  <tr key={item.id || item.batch}>
                    <td><strong>{item.medicine}</strong><small>{item.batch}</small></td>
                    <td className="dashboard-expiry-date">{date(item.expiryDate)}</td>
                    <td className="num">{item.units}</td>
                  </tr>
                ))}</tbody>
              </table>
            </div>
          ) : <Empty>No upcoming expiry alerts.</Empty>}
        </section>

        <section className="dashboard-panel">
          <div className="dashboard-panel-heading">
            <div><h2>Recent Transactions</h2><span>Sales and purchases</span></div>
            <span className="dashboard-count">{data.recentTransactions?.length || 0} records</span>
          </div>
          {data.recentTransactions?.length ? (
            <div className="scroll">
              <table className="tbl dashboard-demo-table">
                <thead><tr><th>Reference</th><th>Type</th><th className="num">Amount</th><th>Date</th></tr></thead>
                <tbody>{data.recentTransactions.map((item) => (
                  <tr key={`${item.type}-${item.id}`}>
                    <td><strong>{item.id}</strong></td>
                    <td><span className={`dashboard-transaction-type ${item.type.toLowerCase()}`}>{item.type}</span></td>
                    <td className="num">{money(item.amount)}</td>
                    <td>{item.date}</td>
                  </tr>
                ))}</tbody>
              </table>
            </div>
          ) : <Empty>No transactions recorded yet.</Empty>}
        </section>

        <section className="dashboard-panel">
          <div className="dashboard-panel-heading">
            <div><h2>Payment Overview</h2><span>Completed sales · last 7 days</span></div>
            <span className="dashboard-period">This month</span>
          </div>
          <div className="dashboard-donut-layout payment-donut-layout">
            <Donut
              segments={payments}
              center={<><strong>{data.paymentCenter || money(0)}</strong><span>{data.paymentCenterCaption || 'received'}</span></>}
              label="Actual payment summary"
            />
            <ul className="dashboard-donut-legend">
              {payments.map((item) => (
                <li key={item.label}>
                  <span><i style={{ background: item.color }} />{item.label}</span>
                  <strong>{money(item.value)}</strong>
                </li>
              ))}
            </ul>
          </div>
          {!payments.length && <Empty>No payments recorded yet.</Empty>}
        </section>
      </div>

      <section className="dashboard-business-summary">
        <div className="dashboard-business-heading">
          <h2>Business Summary</h2>
          <span>Live figures · Reported periods</span>
        </div>
        <div className="dashboard-business-cards">
          {(data.summary || []).map((item) => (
            <article key={item.label}>
              <span>{item.label}</span>
              <strong>{item.value}</strong>
              <small className={item.positive ? 'positive' : ''}>{item.note}</small>
            </article>
          ))}
        </div>
      </section>
    </div>
  );
}

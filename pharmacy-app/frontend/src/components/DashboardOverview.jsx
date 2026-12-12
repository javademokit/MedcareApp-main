import { date, money } from '../fmt';
import { Empty } from './ui';

const SALES_VALUES = [5200, 6100, 5700, 6800, 5250, 7200, 9000];
const COLORS = ['#23a36d', '#efa927', '#e45757', '#3478d4', '#8248c8'];

const demoDate = (offsetDays) => {
  const value = new Date();
  value.setHours(12, 0, 0, 0);
  value.setDate(value.getDate() + offsetDays);
  return value;
};

const isoDate = (value) => [
  value.getFullYear(),
  String(value.getMonth() + 1).padStart(2, '0'),
  String(value.getDate()).padStart(2, '0'),
].join('-');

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

function sampleModel() {
  const salesTrend = SALES_VALUES.map((sales, index) => ({
    date: isoDate(demoDate(index - SALES_VALUES.length + 1)),
    sales,
    bills: [18, 21, 17, 25, 22, 29, 34][index],
  }));
  const expiryAlerts = [
    { medicine: 'Amoxicillin 250mg', batch: 'AMX231', days: 8, units: 10 },
    { medicine: 'Cetirizine 10mg', batch: 'CET456', days: 14, units: 18 },
    { medicine: 'Omeprazole 20mg', batch: 'OME789', days: 24, units: 12 },
    { medicine: 'Azithromycin 500mg', batch: 'AZI123', days: 32, units: 8 },
  ].map((item) => ({ ...item, expiryDate: isoDate(demoDate(item.days)) }));
  const recentTransactions = [
    { id: 'INV-00123', type: 'Sale', amount: 250, days: 0 },
    { id: 'INV-00122', type: 'Sale', amount: 180, days: 0 },
    { id: 'PUR-00089', type: 'Purchase', amount: 450, days: 1 },
    { id: 'PAY-00056', type: 'Payment', amount: 300, days: 1 },
    { id: 'INV-00121', type: 'Sale', amount: 320, days: 2 },
  ].map((item) => ({ ...item, date: date(isoDate(demoDate(-item.days))) }));

  return {
    salesTotal: 45250,
    salesTrend,
    salesSubtitle: 'Last 7 days',
    purchaseTotal: 22680,
    outstanding: 6250,
    overdueInvoices: 0,
    totalCustomers: '1,245',
    customerCaption: '+6.2% from last month',
    lowStockCount: 23,
    inventoryTotal: 856,
    inventory: [
      { label: 'In stock', value: 556, color: '#3478d4' },
      { label: 'Low stock', value: 23, color: '#efa927' },
      { label: 'Out of stock', value: 12, color: '#e45757' },
      { label: 'Expired', value: 7, color: '#8248c8' },
      { label: 'Not stocked', value: 258, color: '#23a36d' },
    ],
    topMedicines: [
      { name: 'Paracetamol 500mg', sales: 2450 },
      { name: 'Amoxicillin 250mg', sales: 2150 },
      { name: 'Cetirizine 10mg', sales: 1850 },
      { name: 'Omeprazole 20mg', sales: 1650 },
      { name: 'Azithromycin 500mg', sales: 1250 },
    ],
    expiryAlerts,
    recentTransactions,
    payments: [
      { label: 'Total received', value: 28450, color: '#23a36d' },
      { label: 'Total pending', value: 6250, color: '#efa927' },
      { label: 'Total overdue', value: 1850, color: '#e45757' },
    ],
    paymentCenter: money(28450),
    paymentCenterCaption: 'received',
    summary: [
      { label: 'Total Revenue', value: money(45250), note: '↑ 12.5%', positive: true },
      { label: 'Total Expenses', value: money(22680), note: '↑ 8.3%', positive: true },
      { label: 'Net Profit', value: money(22570), note: '↑ 15.7%', positive: true },
      { label: 'Gross Margin', value: '49.9%', note: '↑ 6.1%', positive: true },
      { label: 'Total Transactions', value: '324', note: '↑ 9.2%', positive: true },
    ],
  };
}

export default function DashboardOverview({ model, isDemo, onRefresh, refreshing, dataError }) {
  const data = model || sampleModel();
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
  const kpis = data.kpis || [
    { label: 'Total Sales', value: money(45250), change: '+12.5% from last month', icon: '₹', tone: 'teal' },
    { label: 'Total Purchases', value: money(22680), change: '+8.3% from last month', icon: '↗', tone: 'green' },
    { label: 'Total Profit', value: money(22570), change: '+15.7% from last month', icon: '⌁', tone: 'purple' },
    { label: 'Total Customers', value: '1,245', change: '+6.2% from last month', icon: '♙', tone: 'orange' },
    { label: 'Low Stock Items', value: '23', change: '3 more than last month', icon: '!', tone: 'red' },
  ];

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
      {isDemo && (
        <div className="dashboard-demo-notice" role="status">
          Sample data preview · Live pharmacy data will appear here once transactions and stock are recorded.
        </div>
      )}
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
      </section>

      <div className="dashboard-panels dashboard-primary-panels">
        <section className="dashboard-panel">
          <div className="dashboard-panel-heading">
            <div><h2>Sales Overview</h2><span>{data.salesSubtitle || 'Last 7 days'}</span></div>
            <span className="dashboard-period">This week</span>
          </div>
          {salesTrend.length ? (
            <div className="dashboard-line-chart">
              <svg viewBox="0 0 600 220" role="img" aria-label={`${isDemo ? 'Sample ' : ''}sales trend for the last seven days`}>
                <defs>
                  <linearGradient id="sales-area-fill" x1="0" x2="0" y1="0" y2="1">
                    <stop offset="0%" stopColor="#3478d4" stopOpacity=".24" />
                    <stop offset="100%" stopColor="#3478d4" stopOpacity=".02" />
                  </linearGradient>
                </defs>
                {[28, 65, 103, 140, 178].map((y) => (
                  <line className="dashboard-chart-gridline" key={y} x1="42" y1={y} x2="570" y2={y} />
                ))}
                {chartPoints.length > 1 && <>
                  <polygon points={`48,178 ${chartPointList} 540,178`} fill="url(#sales-area-fill)" />
                  <polyline points={chartPointList} fill="none" stroke="#3478d4" strokeWidth="3" strokeLinejoin="round" strokeLinecap="round" />
                </>}
                {chartPoints.map((point) => (
                  <g key={point.date}>
                    <circle cx={point.x} cy={point.y} r="4" fill="#fff" stroke="#3478d4" strokeWidth="2" />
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
            <div><h2>Top Selling Medicines</h2><span>{isDemo ? 'By sales value' : 'Recent completed bills'}</span></div>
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
            <div><h2>Stock Summary</h2><span>{isDemo ? 'Medicine catalogue' : 'Current branch'}</span></div>
          </div>
          <div className="dashboard-donut-layout">
            <Donut
              segments={inventory}
              center={<><strong>{Number(data.inventoryTotal || 0).toLocaleString('en-IN')}</strong><span>items</span></>}
              label={`${isDemo ? 'Sample' : 'Current'} stock summary for ${data.inventoryTotal || 0} medicine items`}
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
            <div><h2>Payment Overview</h2><span>{isDemo ? 'Sample outstanding payments' : 'Completed sales · last 7 days'}</span></div>
            <span className="dashboard-period">This month</span>
          </div>
          <div className="dashboard-donut-layout payment-donut-layout">
            <Donut
              segments={payments}
              center={<><strong>{data.paymentCenter || money(0)}</strong><span>{data.paymentCenterCaption || 'received'}</span></>}
              label={`${isDemo ? 'Sample' : 'Actual'} payment summary`}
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
          <span>{isDemo ? 'Sample figures · This month' : 'Live figures · Reported periods'}</span>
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

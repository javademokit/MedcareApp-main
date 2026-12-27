import { useCallback, useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import api, { errMsg } from '../api';
import { useAuth } from '../auth';
import { date, dateTime, money, stockRequestPatientRange, stockRequestStatusLabel } from '../fmt';
import { Empty } from '../components/ui';
import DashboardOverview from '../components/DashboardOverview';

const PAYMENT_LABELS = { CASH: 'Cash', UPI: 'UPI', CARD: 'Card', CREDIT: 'Customer credit', OTHER: 'Other' };
const PAYMENT_COLORS = ['#14a67d', '#0f8a66', '#6b5bd6', '#f4a62a', '#e45757'];
const localIsoDate = (value) => [
  value.getFullYear(),
  String(value.getMonth() + 1).padStart(2, '0'),
  String(value.getDate()).padStart(2, '0'),
].join('-');

function AdminStockRequestsPanel({
  stockRequests, requestErr, requestBusy, refreshingRequests, onRefresh, onUpdate, onRecordStock,
}) {
  return (
    <section className="panel admin-stock-requests">
      <div className="head">
        <h2>Customer Medicines Request Order Status</h2>
        <div className="row">
          <span className="badge OPEN">{stockRequests.filter((item) => item.status === 'OPEN').length} awaiting order</span>
          <button className="btn ghost sm" disabled={refreshingRequests} onClick={onRefresh}>
            {refreshingRequests ? 'Refreshing...' : 'Refresh'}
          </button>
        </div>
      </div>
      <p className="import-help">It will display all the medicines that the admin has ordered based on customer requests.</p>
      {requestErr && <div className="alert err">{requestErr}</div>}
      {stockRequests.length ? (
        <div className="scroll">
          <table className="tbl">
            <thead><tr><th>Medicine</th><th className="num">Units</th><th>Patient group / age</th><th>Requested by</th><th>Requested</th><th>Mobile / SMS</th><th>Notes</th><th>Status</th><th>Action</th></tr></thead>
            <tbody>
              {stockRequests.map((item) => (
                <tr key={item.id}>
                  <td><b>{item.medicineName}</b></td><td className="num">{item.requestedUnits}</td>
                  <td>{stockRequestPatientRange(item)}</td>
                  <td>{item.requestedBy}</td><td>{dateTime(item.requestedAt)}</td>
                  <td>
                    <div>{item.mobileNo || '—'}</div>
                    {item.smsNotificationStatus && <small>{({
                      SUBMITTED: 'SMS queued',
                      NOT_CONFIGURED: 'SMS not configured',
                      FAILED: 'SMS failed',
                      MISSING_PHONE: 'No mobile number',
                    })[item.smsNotificationStatus] || item.smsNotificationStatus}</small>}
                  </td>
                  <td>{item.notes || item.adminNote || '—'}</td>
                  <td><span className={`badge ${item.status}`}>{stockRequestStatusLabel(item.status)}</span></td>
                  <td className="row">
                    {item.status === 'OPEN' && <>
                      <button className="link" disabled={requestBusy === item.id} onClick={() => onUpdate(item, 'ORDERED')}>Order placed</button>
                      <button className="link" disabled={requestBusy === item.id} onClick={() => onUpdate(item, 'REJECTED')}>Reject</button>
                    </>}
                    {item.status === 'ORDERED' && <>
                      <button className="link" disabled={requestBusy === item.id} onClick={() => onRecordStock(item)}>Record stock</button>
                      {item.medicineId && <button className="link" disabled={requestBusy === item.id} onClick={() => onUpdate(item, 'FULFILLED')}>Mark received</button>}
                      <button className="link" disabled={requestBusy === item.id} onClick={() => onUpdate(item, 'REJECTED')}>Reject</button>
                    </>}
                    {item.status === 'FULFILLED' && item.smsNotificationStatus !== 'SUBMITTED' && item.mobileNo && (
                      <button className="link" disabled={requestBusy === item.id}
                        onClick={() => onUpdate(item, 'FULFILLED')}>Retry SMS</button>
                    )}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      ) : !requestErr && <Empty>No staff stock requests.</Empty>}
    </section>
  );
}

function buildLiveModel({ summary, sales, purchasePage, batches, medicines, expiries, rangeLabel }) {
  const salesTrend = summary.salesTrend || [];
  const lowStock = summary.lowStock || [];
  const purchaseTotals = summary.purchaseTotals;
  const salesTotal = salesTrend.reduce((total, day) => total + Number(day.sales || 0), 0);
  const billsTotal = salesTrend.reduce((total, day) => total + Number(day.bills || 0), 0);
  const completedSales = sales.filter((sale) => sale.status === 'COMPLETED');
  const customers = new Set(completedSales.map((sale) => sale.customerPhone).filter(Boolean));
  const medicineSales = new Map();

  completedSales.forEach((sale) => {
    (sale.items || []).forEach((item) => {
      const id = item.medicineId || item.name || 'unknown';
      const current = medicineSales.get(id) || { id, name: item.name || 'Medicine', sales: 0, units: 0 };
      current.sales += Number(item.total || 0);
      current.units += Number(item.qty || 0);
      medicineSales.set(id, current);
    });
  });

  const recentSales = sales.map((sale) => ({
    id: sale.invoiceNo,
    type: sale.status === 'COMPLETED' ? 'Sale' : 'Cancelled sale',
    amount: Number(sale.grandTotal || 0),
    date: dateTime(sale.invoiceDate) || '—',
    sortDate: new Date(sale.invoiceDate || 0).getTime(),
  }));
  const purchases = purchasePage?.purchases || [];
  const recentPurchases = purchases.map((purchase) => ({
    id: purchase.supplierInvoiceNo || purchase.id,
    type: purchase.status === 'VOIDED' ? 'Voided purchase' : 'Purchase',
    amount: Number(purchase.total || 0),
    // the dashboard counts a purchase on the day it was uploaded, not on its invoice date
    date: date(purchase.receivedDate || purchase.invoiceDate) || '—',
    sortDate: new Date(`${purchase.receivedDate || purchase.invoiceDate || '1970-01-01'}T12:00:00`).getTime(),
  }));
  const recentTransactions = [...recentSales, ...recentPurchases]
    .sort((a, b) => b.sortDate - a.sortDate)
    .slice(0, 20);

  const activeMedicineIds = new Set(medicines.filter((medicine) => medicine.active !== false).map((medicine) => medicine.id));
  // Only medicines that still have some stock are "low stock"; 0 units is "out of stock".
  const lowStockIds = new Set(lowStock
    .filter((item) => Number(item.stock) > 0)
    .map((item) => item.medicineId));
  const today = localIsoDate(new Date());
  const sellableIds = new Set(batches
    .filter((batch) => batch.status === 'ACTIVE' && Number(batch.qtyAvailable) > 0 && batch.expiryDate > today)
    .map((batch) => batch.medicineId));
  const expiredIds = new Set(batches
    .filter((batch) => Number(batch.qtyAvailable) > 0 && batch.expiryDate <= today)
    .map((batch) => batch.medicineId));
  const lowStockCount = [...lowStockIds].filter((id) => activeMedicineIds.has(id)).length;
  // medicines that had stock in this branch and are now sold out (0 sellable units)
  const soldOutItems = lowStock.filter((item) => Number(item.stock) <= 0 && activeMedicineIds.has(item.medicineId));
  const restockList = [
    ...soldOutItems.map((item) => ({ ...item, status: 'OUT' })),
    ...lowStock.filter((item) => lowStockIds.has(item.medicineId) && activeMedicineIds.has(item.medicineId))
      .map((item) => ({ ...item, status: 'LOW' })),
  ];
  const inStockCount = [...sellableIds].filter((id) => activeMedicineIds.has(id) && !lowStockIds.has(id)).length;
  const expiredCount = [...expiredIds].filter((id) => activeMedicineIds.has(id) && !sellableIds.has(id) && !lowStockIds.has(id)).length;
  // Out of stock = bought before and now sold out (same list as the Low / Out of Stock card).
  // Medicines only in the catalogue, never bought in this branch, are counted separately.
  const outOfStockCount = soldOutItems.filter((item) => !expiredIds.has(item.medicineId)).length;
  const neverStockedCount = Math.max(0, activeMedicineIds.size - lowStockCount - inStockCount - expiredCount - outOfStockCount);
  const inventory = [
    { label: 'In stock', value: inStockCount, color: '#0f8a66' },
    { label: 'Low stock', value: lowStockCount, color: '#f4a62a' },
    { label: 'Out of stock', value: outOfStockCount, color: '#e45757' },
    { label: 'Expired', value: expiredCount, color: '#6b5bd6' },
    { label: 'Not purchased yet', value: neverStockedCount, color: '#b8c4bf' },
  ];
  const payments = (summary.paymentBreakdown || []).map((item, index) => ({
    label: PAYMENT_LABELS[item.paymentMode] || item.paymentMode,
    value: Number(item.sales || 0),
    color: PAYMENT_COLORS[index % PAYMENT_COLORS.length],
  }));
  const paymentTotal = payments.reduce((total, item) => total + item.value, 0);
  const purchaseMonth = Number(summary.purchaseRangeTotal ?? purchaseTotals?.month ?? 0);
  const purchaseCount = summary.purchaseRangeCount ?? purchasePage?.total ?? 0;
  const hasProfit = summary.totalProfit !== undefined && summary.totalProfit !== null;
  const totalProfit = Number(summary.totalProfit || 0);
  const costOfGoods = Number(summary.costOfGoodsSold || 0);

  return {
    salesTotal,
    salesTrend,
    salesSubtitle: `${rangeLabel} · ${billsTotal} completed bills`,
    salesTotalLabel: `Sales · ${rangeLabel}`,
    purchaseTotal: purchaseMonth,
    totalProfit,
    totalCustomers: customers.size,
    lowStockCount,
    restockList,
    inventoryTotal: activeMedicineIds.size,
    inventory,
    topMedicines: [...medicineSales.values()]
      .sort((a, b) => b.sales - a.sales)
      .slice(0, 5),
    expiryAlerts: expiries.map((item) => ({
      id: item.id,
      medicine: item.medicineName,
      batch: item.batchNo,
      expiryDate: item.expiryDate,
      units: item.qtyAvailable,
    })),
    recentTransactions,
    payments,
    paymentCenter: money(paymentTotal),
    paymentCenterCaption: 'sales',
    kpis: [
      { label: `Total Sales · ${rangeLabel}`, value: money(salesTotal), change: `${billsTotal} completed bills`, icon: '₹', tone: 'teal' },
      { label: `Purchases · ${rangeLabel}`, value: purchaseTotals ? money(purchaseMonth) : '—', change: `${purchaseCount} purchase invoices`, icon: '↗', tone: 'green' },
      { label: `Total Profit · ${rangeLabel}`, value: hasProfit ? money(totalProfit) : '—', change: hasProfit ? `Sales ex-GST ${money(Number(summary.salesExGst || 0))} − cost ${money(costOfGoods)}` : 'Restart backend to calculate', icon: '₹', tone: 'purple' },
      { label: `Customers · ${rangeLabel}`, value: customers.size.toLocaleString('en-IN'), change: `Unique buyers in ${sales.length} bills`, icon: '♙', tone: 'orange' },
      { label: 'Low / Out of Stock', value: (lowStockCount + soldOutItems.length).toLocaleString('en-IN'), change: `${lowStockCount} low (≤10% left) · ${soldOutItems.length} sold out`, icon: '!', tone: 'red' },
    ],
    summary: [
      { label: `Sales · ${rangeLabel}`, value: money(salesTotal), note: `${billsTotal} completed bills` },
      { label: `Purchases · ${rangeLabel}`, value: purchaseTotals ? money(purchaseMonth) : '—', note: `${purchaseCount} purchase invoices` },
      { label: 'Total profit', value: hasProfit ? money(totalProfit) : '—', note: 'Sales excluding GST minus cost price of medicines sold' },
      { label: 'Recent transactions', value: recentTransactions.length.toString(), note: 'Latest sales and purchase records' },
    ],
  };
}

export default function Dashboard() {
  const { hasRole } = useAuth();
  const navigate = useNavigate();
  const isAdmin = hasRole('ADMIN', 'MANAGER');
  const canViewPurchases = hasRole('ADMIN', 'MANAGER', 'STOREKEEPER', 'AUDITOR');
  const [summary, setSummary] = useState(null);
  const [expiries, setExpiries] = useState([]);
  const [smsDays, setSmsDays] = useState([]);
  const [sales, setSales] = useState([]);
  const [purchasePage, setPurchasePage] = useState(null);
  const [batches, setBatches] = useState([]);
  const [medicines, setMedicines] = useState([]);
  const [range, setRange] = useState(() => {
    const to = localIsoDate(new Date());
    const from = new Date(); from.setDate(from.getDate() - 6);
    return { from: localIsoDate(from), to };
  });
  const [dashboardError, setDashboardError] = useState('');
  const [dashboardRefreshing, setDashboardRefreshing] = useState(false);
  const [stockRequests, setStockRequests] = useState([]);
  const [requestErr, setRequestErr] = useState('');
  const [requestBusy, setRequestBusy] = useState('');
  const [refreshingRequests, setRefreshingRequests] = useState(false);

  const loadStockRequests = useCallback(async () => {
    try {
      const { data } = await api.get('/stock-requests/admin');
      setStockRequests(data);
      setRequestErr('');
    } catch (e) {
      setRequestErr(errMsg(e));
    }
  }, []);

  const loadDashboardData = useCallback(async () => {
    setDashboardRefreshing(true);
    const tasks = [
      { key: 'summary', label: 'Dashboard summary', request: api.get('/dashboard', { params: { from: range.from, to: range.to } }) },
      { key: 'expiries', label: 'Expiry alerts', request: api.get('/inventory/expiring', { params: { days: 90 } }) },
      { key: 'batches', label: 'Inventory batches', request: api.get('/inventory/batches') },
      { key: 'medicines', label: 'Medicine catalogue', request: api.get('/medicines', { params: { limit: 500 } }) },
      { key: 'sales', label: 'Recent sales', request: api.get('/sales', { params: { limit: 200, from: range.from, to: range.to } }) },
      { key: 'sms', label: 'SMS count', request: api.get('/dashboard/sms', { params: { days: Math.min(366, Math.max(1, Math.round((Date.now() - new Date(`${range.from}T00:00:00`).getTime()) / 86400000) + 1)) } }) },
    ];
    if (canViewPurchases) {
      tasks.push({ key: 'purchases', label: 'Recent purchases', request: api.get('/purchases', { params: { page: 0, pageSize: 20, from: range.from, to: range.to, byUploadedDate: true, sort: 'receivedDate' } }) });
    }

    const results = await Promise.allSettled(tasks.map((task) => task.request));
    const values = {};
    const errors = [];
    results.forEach((result, index) => {
      const task = tasks[index];
      if (result.status === 'fulfilled') values[task.key] = result.value.data;
      else errors.push(`${task.label}: ${errMsg(result.reason)}`);
    });
    if (values.summary) setSummary(values.summary);
    if (values.expiries) setExpiries(values.expiries.slice(0, 8));
    if (values.batches) setBatches(values.batches);
    if (values.medicines) setMedicines(values.medicines);
    if (values.sales) setSales(values.sales);
    if (values.sms) setSmsDays(values.sms);
    setPurchasePage(values.purchases || null);
    setDashboardError(errors.join(' · '));
    setDashboardRefreshing(false);
  }, [canViewPurchases, range.from, range.to]);

  useEffect(() => {
    loadDashboardData();
    if (!isAdmin) return undefined;
    loadStockRequests();
    const interval = window.setInterval(loadStockRequests, 15000);
    return () => window.clearInterval(interval);
  }, [isAdmin, loadDashboardData, loadStockRequests]);

  const updateStockRequest = async (item, status, medicineId = item.medicineId) => {
    setRequestBusy(item.id);
    setRequestErr('');
    try {
      await api.patch(`/stock-requests/${item.id}`, { status, ...(medicineId ? { medicineId } : {}) });
      await loadStockRequests();
    } catch (e) {
      setRequestErr(errMsg(e));
    } finally {
      setRequestBusy('');
    }
  };

  const refreshRequests = async () => {
    setRefreshingRequests(true);
    try {
      await loadStockRequests();
    } finally {
      setRefreshingRequests(false);
    }
  };

  if (!summary) return <div className="empty">{dashboardError || 'Loading dashboard...'}</div>;

  const purchaseRecords = purchasePage?.purchases || [];
  const rangeLabel = range.from === range.to ? date(range.from) : `${date(range.from)} – ${date(range.to)}`;
  const model = buildLiveModel({ summary, sales, purchasePage, batches, medicines, expiries, rangeLabel });
  const today = localIsoDate(new Date());
  const daysAgo = (n) => { const d = new Date(); d.setDate(d.getDate() - n); return localIsoDate(d); };
  const earliest = daysAgo(14); // dates before this are greyed out and cannot be picked
  const presets = [
    ['Today', today, today], ['Last 7 days', daysAgo(6), today],
    ['Last 15 days', daysAgo(14), today],
  ];
  const clampDate = (value) => (value < earliest ? earliest : value > today ? today : value);
  const pickFrom = (raw) => { if (!raw) return; const value = clampDate(raw); setRange((r) => ({ from: value, to: value > r.to ? value : r.to })); };
  const pickTo = (raw) => { if (!raw) return; const value = clampDate(raw); setRange((r) => ({ from: value < r.from ? value : r.from, to: value })); };
  const rangeBar = (
    <div className="dash-range" style={{ display: 'flex', flexWrap: 'wrap', alignItems: 'center', gap: 10, margin: '0 0 14px' }}>
      <strong style={{ fontSize: 14 }}>Date range</strong>
      <label style={{ display: 'flex', alignItems: 'center', gap: 6, fontSize: 13 }}>From
        <input type="date" value={range.from} min={earliest} max={today} onChange={(e) => pickFrom(e.target.value)} />
      </label>
      <label style={{ display: 'flex', alignItems: 'center', gap: 6, fontSize: 13 }}>To
        <input type="date" value={range.to} min={earliest} max={today} onChange={(e) => pickTo(e.target.value)} />
      </label>
      {presets.map(([label, from, to]) => (
        <button key={label} type="button" className="btn ghost sm"
          style={range.from === from && range.to === to ? { fontWeight: 700 } : undefined}
          onClick={() => setRange({ from, to })}>{label}</button>
      ))}
    </div>
  );
  const stockRequestsPanel = isAdmin && (
    <AdminStockRequestsPanel
      stockRequests={stockRequests}
      requestErr={requestErr}
      requestBusy={requestBusy}
      refreshingRequests={refreshingRequests}
      onRefresh={refreshRequests}
      onUpdate={updateStockRequest}
      onRecordStock={(item) => navigate('/purchases', { state: { stockRequest: item } })}
    />
  );

  return (
    <>
      {rangeBar}
      <DashboardOverview
        model={model}
        onRefresh={loadDashboardData}
        refreshing={dashboardRefreshing}
        dataError={dashboardError}
        smsDays={smsDays}
      />
      {stockRequestsPanel}
    </>
  );
}

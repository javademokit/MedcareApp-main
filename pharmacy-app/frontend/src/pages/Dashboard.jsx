import { useCallback, useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import api, { errMsg } from '../api';
import { useAuth } from '../auth';
import { date, dateTime, money, stockRequestPatientRange, stockRequestStatusLabel } from '../fmt';
import { Empty } from '../components/ui';
import DashboardOverview from '../components/DashboardOverview';

const PAYMENT_LABELS = { CASH: 'Cash', UPI: 'UPI', CARD: 'Card', CREDIT: 'Customer credit', OTHER: 'Other' };
const PAYMENT_COLORS = ['#23a36d', '#3478d4', '#8248c8', '#efa927', '#e45757'];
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
        <h2>Staff stock requests</h2>
        <div className="row">
          <span className="badge OPEN">{stockRequests.filter((item) => item.status === 'OPEN').length} awaiting order</span>
          <button className="btn ghost sm" disabled={refreshingRequests} onClick={onRefresh}>
            {refreshingRequests ? 'Refreshing...' : 'Refresh'}
          </button>
        </div>
      </div>
      <p className="import-help">For an ordered request, select Record stock to enter the supplier invoice, package quantity, and MRP. This creates the batch used for invoice generation; the request is marked received and the availability SMS is sent after stock is saved.</p>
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

function buildLiveModel({ summary, sales, purchasePage, batches, medicines, expiries }) {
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
    date: date(purchase.invoiceDate) || '—',
    sortDate: new Date(`${purchase.invoiceDate || '1970-01-01'}T12:00:00`).getTime(),
  }));
  const recentTransactions = [...recentSales, ...recentPurchases]
    .sort((a, b) => b.sortDate - a.sortDate)
    .slice(0, 5);

  const activeMedicineIds = new Set(medicines.filter((medicine) => medicine.active !== false).map((medicine) => medicine.id));
  const lowStockIds = new Set(lowStock.map((item) => item.medicineId));
  const today = localIsoDate(new Date());
  const sellableIds = new Set(batches
    .filter((batch) => batch.status === 'ACTIVE' && Number(batch.qtyAvailable) > 0 && batch.expiryDate > today)
    .map((batch) => batch.medicineId));
  const expiredIds = new Set(batches
    .filter((batch) => Number(batch.qtyAvailable) > 0 && batch.expiryDate <= today)
    .map((batch) => batch.medicineId));
  const lowStockCount = [...lowStockIds].filter((id) => activeMedicineIds.has(id)).length;
  const inStockCount = [...sellableIds].filter((id) => activeMedicineIds.has(id) && !lowStockIds.has(id)).length;
  const expiredCount = [...expiredIds].filter((id) => activeMedicineIds.has(id) && !sellableIds.has(id) && !lowStockIds.has(id)).length;
  const noStockCount = Math.max(0, activeMedicineIds.size - lowStockCount - inStockCount - expiredCount);
  const inventory = [
    { label: 'In stock', value: inStockCount, color: '#3478d4' },
    { label: 'Low stock', value: lowStockCount, color: '#efa927' },
    { label: 'Out of stock', value: noStockCount, color: '#e45757' },
    { label: 'Expired', value: expiredCount, color: '#8248c8' },
  ];
  const payments = (summary.paymentBreakdown || []).map((item, index) => ({
    label: PAYMENT_LABELS[item.paymentMode] || item.paymentMode,
    value: Number(item.sales || 0),
    color: PAYMENT_COLORS[index % PAYMENT_COLORS.length],
  }));
  const paymentTotal = payments.reduce((total, item) => total + item.value, 0);
  const purchaseMonth = Number(purchaseTotals?.month || 0);
  const outstanding = Number(purchaseTotals?.outstanding || 0);
  const overdueInvoices = Number(purchaseTotals?.overdueInvoices || 0);

  return {
    salesTotal,
    salesTrend,
    salesSubtitle: `Last 7 days · ${billsTotal} completed bills`,
    salesTotalLabel: 'Sales · last 7 days',
    purchaseTotal: purchaseMonth,
    outstanding,
    totalCustomers: customers.size,
    lowStockCount,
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
      { label: 'Total Sales · 7 days', value: money(salesTotal), change: `${billsTotal} completed bills`, icon: '₹', tone: 'teal' },
      { label: 'Purchases · this month', value: purchaseTotals ? money(purchaseMonth) : '—', change: `${purchasePage?.total || 0} purchase invoices`, icon: '↗', tone: 'green' },
      { label: 'Supplier Outstanding', value: purchaseTotals ? money(outstanding) : '—', change: `${overdueInvoices} overdue invoices`, icon: '⌁', tone: 'purple' },
      { label: 'Customers · recent bills', value: customers.size.toLocaleString('en-IN'), change: `Unique buyers in latest ${sales.length} bills`, icon: '♙', tone: 'orange' },
      { label: 'Low Stock Items', value: lowStockCount.toLocaleString('en-IN'), change: 'Below reorder level', icon: '!', tone: 'red' },
    ],
    summary: [
      { label: 'Sales · last 7 days', value: money(salesTotal), note: `${billsTotal} completed bills` },
      { label: 'Purchases · this month', value: purchaseTotals ? money(purchaseMonth) : '—', note: `${purchasePage?.total || 0} invoices on current page` },
      { label: 'Supplier outstanding', value: purchaseTotals ? money(outstanding) : '—', note: `${overdueInvoices} overdue invoices` },
      { label: 'Net profit', value: '—', note: 'Not calculated from available cost data' },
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
  const [sales, setSales] = useState([]);
  const [purchasePage, setPurchasePage] = useState(null);
  const [batches, setBatches] = useState([]);
  const [medicines, setMedicines] = useState([]);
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
      { key: 'summary', label: 'Dashboard summary', request: api.get('/dashboard') },
      { key: 'expiries', label: 'Expiry alerts', request: api.get('/inventory/expiring', { params: { days: 90 } }) },
      { key: 'batches', label: 'Inventory batches', request: api.get('/inventory/batches') },
      { key: 'medicines', label: 'Medicine catalogue', request: api.get('/medicines', { params: { limit: 500 } }) },
      { key: 'sales', label: 'Recent sales', request: api.get('/sales', { params: { limit: 50 } }) },
    ];
    if (canViewPurchases) {
      tasks.push({ key: 'purchases', label: 'Recent purchases', request: api.get('/purchases', { params: { page: 0, pageSize: 10 } }) });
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
    setPurchasePage(values.purchases || null);
    setDashboardError(errors.join(' · '));
    setDashboardRefreshing(false);
  }, [canViewPurchases]);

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
  const hasLiveActivity = Number(summary.todaySales) > 0 || Number(summary.todayBills) > 0
    || (summary.salesTrend || []).some((day) => Number(day.sales || 0) > 0 || Number(day.bills || 0) > 0)
    || (summary.paymentBreakdown || []).some((method) => Number(method.sales || 0) > 0)
    || (summary.lowStock || []).length > 0 || Number(summary.expiringSoon) > 0 || Number(summary.expired) > 0
    || expiries.length > 0 || Number(summary.purchaseTotals?.month || 0) > 0
    || Number(purchasePage?.total || 0) > 0 || sales.length > 0 || batches.length > 0
    || medicines.some((medicine) => medicine.active !== false);
  const model = hasLiveActivity
    ? buildLiveModel({ summary, sales, purchasePage, batches, medicines, expiries })
    : null;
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
      <DashboardOverview
        model={model}
        isDemo={!hasLiveActivity}
        onRefresh={loadDashboardData}
        refreshing={dashboardRefreshing}
        dataError={dashboardError}
      />
      {stockRequestsPanel}
    </>
  );
}

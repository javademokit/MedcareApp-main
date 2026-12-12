import { useCallback, useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import api, { errMsg } from '../api';
import { useAuth } from '../auth';
import { dateTime, money, stockRequestPatientRange, stockRequestStatusLabel } from '../fmt';
import { Empty, ExpiryChip } from '../components/ui';
import DemoDashboard from '../components/DemoDashboard';

const PAYMENT_LABELS = { CASH: 'Cash', UPI: 'UPI', CARD: 'Card', CREDIT: 'Customer credit', OTHER: 'Other' };
const billLabel = (count) => `${count} ${count === 1 ? 'bill' : 'bills'}`;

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

export default function Dashboard() {
  const { hasRole } = useAuth();
  const navigate = useNavigate();
  const isAdmin = hasRole('ADMIN', 'MANAGER');
  const [d, setD] = useState(null);
  const [exp, setExp] = useState([]);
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

  useEffect(() => {
    api.get('/dashboard').then((r) => setD(r.data));
    api.get('/inventory/expiring', { params: { days: 90 } }).then((r) => setExp(r.data.slice(0, 8)));
    if (!isAdmin) return undefined;
    loadStockRequests();
    const interval = window.setInterval(loadStockRequests, 15000);
    return () => window.clearInterval(interval);
  }, [isAdmin, loadStockRequests]);
  if (!d) return <div className="empty">Loading dashboard...</div>;

  const updateStockRequest = async (item, status, medicineId = item.medicineId) => {
    setRequestBusy(item.id);
    setRequestErr('');
    try {
      await api.patch(`/stock-requests/${item.id}`, { status, ...(medicineId ? { medicineId } : {}) });
      try {
        const { data } = await api.get('/stock-requests/admin');
        setStockRequests(data);
      } catch (e) {
        setRequestErr(`Request updated, but the list could not refresh: ${errMsg(e)}`);
      }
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

  const salesTrend = d.salesTrend || [];
  const paymentBreakdown = d.paymentBreakdown || [];
  const lowStock = d.lowStock || [];
  const hasPurchaseActivity = Object.values(d.purchaseTotals || {}).some((value) => Number(value) > 0);
  const hasLiveActivity = Number(d.todaySales) > 0 || Number(d.todayBills) > 0
    || salesTrend.some((day) => Number(day.sales || 0) > 0 || Number(day.bills || 0) > 0)
    || paymentBreakdown.some((method) => Number(method.sales || 0) > 0)
    || lowStock.length > 0 || Number(d.expiringSoon) > 0 || Number(d.expired) > 0
    || exp.length > 0 || hasPurchaseActivity;
  if (!hasLiveActivity) return <><DemoDashboard />{stockRequestsPanel}</>;

  const salesTotal = salesTrend.reduce((sum, day) => sum + Number(day.sales || 0), 0);
  const billsTotal = salesTrend.reduce((sum, day) => sum + Number(day.bills || 0), 0);
  const maxDaySales = Math.max(1, ...salesTrend.map((day) => Number(day.sales || 0)));
  const paymentTotal = paymentBreakdown.reduce((sum, method) => sum + Number(method.sales || 0), 0);

  return (
    <>
      <div className="head"><h1>Today at the counter</h1></div>
      <div className="ledger">
        <div><span>Sales today</span><b>{money(d.todaySales)}</b></div>
        <div><span>Bills today</span><b>{d.todayBills}</b></div>
        <div><span>Batches expiring in 90 days</span><b style={{ color: d.expiringSoon ? 'var(--amber)' : undefined }}>{d.expiringSoon}</b></div>
        <div><span>Expired batches still in stock</span><b style={{ color: d.expired ? 'var(--red)' : undefined }}>{d.expired}</b></div>
      </div>
      {d.purchaseTotals && <div className="ledger">
        <div><span>Purchases today</span><b>{money(d.purchaseTotals.today)}</b></div>
        <div><span>Purchases this month</span><b>{money(d.purchaseTotals.month)}</b></div>
        <div><span>Supplier outstanding</span><b>{money(d.purchaseTotals.outstanding)}</b></div>
        <div><span>Overdue supplier invoices</span><b>{d.purchaseTotals.overdueInvoices}</b></div>
      </div>}
      <div className="grid2 report-grid">
        <section className="report-card">
          <div className="report-heading">
            <div><h2>Sales trend</h2><span>Last 7 days · {billLabel(billsTotal)}</span></div>
            <b>{money(salesTotal)}</b>
          </div>
          {salesTotal > 0 ? (
            <div className="sales-chart" role="img" aria-label={`Sales over the last 7 days: ${money(salesTotal)} across ${billLabel(billsTotal)}`}>
              {salesTrend.map((day) => {
                const amount = Number(day.sales || 0);
                const localDate = new Date(`${day.date}T12:00:00`);
                return (
                  <div className="sales-day" key={day.date} title={`${localDate.toLocaleDateString('en-IN', { weekday: 'long', day: 'numeric', month: 'long' })}: ${money(amount)}, ${billLabel(day.bills)}`}>
                    <div className="sales-bar-track" aria-hidden="true">
                      <div className="sales-bar" style={{ height: `${amount ? Math.max((amount / maxDaySales) * 100, 4) : 0}%` }} />
                    </div>
                    <span>{localDate.toLocaleDateString('en-IN', { day: 'numeric', month: 'short' })}</span>
                    <small>{billLabel(day.bills)}</small>
                  </div>
                );
              })}
            </div>
          ) : <Empty>No completed sales in the last 7 days.</Empty>}
        </section>
        <section className="report-card">
          <div className="report-heading">
            <div><h2>Sales by payment method</h2><span>Last 7 days</span></div>
            <b>{paymentBreakdown.length} methods</b>
          </div>
          {paymentTotal > 0 ? (
            <div className="payment-chart">
              {paymentBreakdown.map((method) => {
                const amount = Number(method.sales || 0);
                const share = (amount / paymentTotal) * 100;
                return (
                  <div className="payment-item" key={method.paymentMode}>
                    <div className="payment-item-heading">
                      <strong>{PAYMENT_LABELS[method.paymentMode] || method.paymentMode}</strong>
                      <b>{money(amount)}</b>
                    </div>
                    <div className="payment-track" aria-hidden="true"><div style={{ width: `${share}%` }} /></div>
                    <small>{billLabel(method.bills)} · {share.toFixed(1)}%</small>
                  </div>
                );
              })}
            </div>
          ) : <Empty>No completed sales in the last 7 days.</Empty>}
        </section>
      </div>
      <section className="report-card inventory-report">
        <div className="report-heading">
          <div><h2>Lowest stock medicines</h2><span>Stock on hand compared with reorder level</span></div>
          <b>{lowStock.length} below level</b>
        </div>
        {lowStock.length ? (
          <div className="stock-chart">
            {lowStock.slice(0, 6).map((item) => {
              const stock = Number(item.stock || 0);
              const reorderLevel = Number(item.reorderLevel || 0);
              const fill = reorderLevel > 0 ? Math.min((stock / reorderLevel) * 100, 100) : 0;
              return (
                <div className="stock-item" key={item.medicineId} title={`${item.name}: ${stock} units in stock, reorder at ${reorderLevel}`}>
                  <div className="stock-item-heading">
                    <strong>{item.name}</strong>
                    <b className={stock === 0 ? 'out-of-stock' : ''}>{stock} / {reorderLevel}</b>
                  </div>
                  <div className="stock-track" aria-hidden="true">
                    <div className={stock === 0 ? 'out-of-stock' : ''} style={{ width: `${fill}%` }} />
                  </div>
                </div>
              );
            })}
          </div>
        ) : <Empty>No medicines are below their reorder levels.</Empty>}
      </section>
      {stockRequestsPanel}
      <div className="grid2">
        <div>
          <h2>Expiring or expired</h2>
          <div className="scroll">
            <table className="tbl">
              <thead><tr><th>Medicine</th><th>Batch</th><th>Expiry</th><th className="num">Units</th></tr></thead>
              <tbody>
                {exp.map((b) => (
                  <tr key={b.id}><td>{b.medicineName}</td><td>{b.batchNo}</td><td><ExpiryChip value={b.expiryDate} /></td><td className="num">{b.qtyAvailable}</td></tr>
                ))}
              </tbody>
            </table>
          </div>
          {!exp.length && <Empty>No batches near expiry.</Empty>}
        </div>
        <div>
          <h2>Below reorder level</h2>
          <div className="scroll">
            <table className="tbl">
              <thead><tr><th>Medicine</th><th className="num">In stock</th><th className="num">Reorder at</th></tr></thead>
              <tbody>
                {d.lowStock.map((r) => (
                  <tr key={r.medicineId}><td>{r.name}</td><td className="num" style={{ color: 'var(--red)', fontWeight: 600 }}>{r.stock}</td><td className="num">{r.reorderLevel}</td></tr>
                ))}
              </tbody>
            </table>
          </div>
          {!d.lowStock.length && <Empty>Everything is above its reorder level.</Empty>}
        </div>
      </div>
    </>
  );
}

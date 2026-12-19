import { useCallback, useEffect, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import api, { errMsg } from '../api';
import { date, dateTime, money } from '../fmt';
import { Modal } from '../components/ui';
import './AuditRuns.css';

const TABS = ['Exceptions', 'Suppliers', 'Days', 'Stock', 'Tax', 'History'];

export default function AuditRunDetail() {
  const { id } = useParams();
  const user = JSON.parse(localStorage.getItem('user') || 'null');
  const roles = user?.roles || [];
  const isAdmin = roles.includes('ADMIN');
  const canApprove = isAdmin || roles.includes('MANAGER');
  const [run, setRun] = useState(null);
  const [tab, setTab] = useState('Exceptions');
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  const [unlock, setUnlock] = useState(null);
  const [detail, setDetail] = useState(null);

  const load = useCallback(() => api.get(`/audit-runs/${id}`).then((r) => { setRun(r.data); return r.data; }).catch((e) => setError(errMsg(e))), [id]);
  useEffect(() => {
    load();
    const t = setInterval(() => { load(); }, 3000);
    return () => clearInterval(t);
  }, [load]);
  useEffect(() => { if (run && run.status !== 'RUNNING' && run.status !== 'FAILED') api.post(`/audit-runs/${id}/seen`).catch(() => {}); }, [id, run?.status]); // eslint-disable-line

  const act = async (path, body) => {
    setBusy(true); setError('');
    try { const { data } = await api.post(`/audit-runs/${id}/${path}`, body || {}); setRun(data); }
    catch (e) { setError(errMsg(e)); } finally { setBusy(false); }
  };

  const download = async (ext) => {
    try {
      const { data } = await api.get(`/audit-runs/${id}/export.${ext}`, { responseType: 'blob' });
      const url = URL.createObjectURL(data);
      const a = document.createElement('a');
      a.href = url; a.download = `${run.runNo}.${ext}`; a.click();
      URL.revokeObjectURL(url);
    } catch (e) { setError(errMsg(e)); }
  };

  if (!run) return <div className="muted">{error || 'Loading'}</div>;
  const s = run.summary;
  const running = run.status === 'RUNNING';

  return (
    <div>
      <div className="au-head">
        <div>
          <Link to="/audit">All audits</Link>
          <h2 style={{ margin: '4px 0' }}>{run.runNo}: {date(run.fromDate)} to {date(run.toDate)} <span className={`au-st ${run.status}`}>{run.status}</span></h2>
          <div className="muted">{run.supplierIds?.length ? `${run.supplierIds.length} suppliers` : 'All suppliers'} · run by {run.createdBy}{run.completedAt ? ` · finished ${dateTime(run.completedAt)}` : ''}</div>
        </div>
        <div className="au-actions">
          {!running && run.status !== 'LOCKED' && <button className="btn ghost" disabled={busy} onClick={() => act('rerun')}>Re-run</button>}
          {run.status === 'DRAFT' && <button className="btn" disabled={busy} onClick={() => act('review')}>Mark reviewed</button>}
          {run.status === 'REVIEWED' && canApprove && <button className="btn" disabled={busy} onClick={() => act('approve')}>Approve</button>}
          {run.status === 'APPROVED' && canApprove && <button className="btn" disabled={busy} onClick={() => act('lock')}>Lock period</button>}
          {run.status === 'LOCKED' && isAdmin && <button className="btn danger" disabled={busy} onClick={() => setUnlock('')}>Unlock</button>}
          {s && <button className="btn ghost" onClick={() => download('xlsx')}>Excel</button>}
          {s && <button className="btn ghost" onClick={() => download('pdf')}>PDF</button>}
        </div>
      </div>
      {error && <div className="err">{error}</div>}
      {run.warnings?.map((w) => <div key={w} className="au-warn">{w}</div>)}
      {running && (
        <div className="au-new"><strong>{run.progress || 'Running'}</strong><div className="au-bar"><i style={{ width: '60%' }} /></div>
          <div className="muted">Large periods can take a minute. You can leave this page. You will see a notification when it is ready.</div></div>
      )}
      {run.status === 'FAILED' && <div className="err">The audit failed: {run.error}. Use Re-run to try again.</div>}
      {s && !running && (
        <>
          <div className="au-kpis">
            <div className="au-kpi"><span>Total purchase</span><strong>{money(s.totalPurchase)}</strong><small>{s.purchaseInvoices} invoices, returns {money(s.purchaseReturns)}</small></div>
            <div className="au-kpi"><span>Total sales</span><strong>{money(s.totalSales)}</strong><small>{s.salesBills} bills, {s.cancelledBills} cancelled</small></div>
            <div className="au-kpi"><span>Gross margin</span><strong>{money(s.grossProfit)}</strong><small>{s.grossMarginPercent}% of sales excl. GST</small></div>
            <div className="au-kpi"><span>Stock variance</span><strong>{money(s.stockVarianceValue)}</strong><small>{s.stockVarianceQty} units{s.physicalCountUsed ? `, count of ${date(s.physicalCountDate)} used` : ', no physical count in period'}</small></div>
            <div className="au-kpi"><span>Exceptions</span><strong>{s.exceptions}</strong>
              <small><span className="au-sev high">{s.high}</span> high <span className="au-sev medium">{s.medium}</span> med <span className="au-sev low">{s.low}</span> low</small></div>
          </div>
          <div className="tabs">{TABS.map((t) => <button key={t} className={tab === t ? 'on' : ''} onClick={() => setTab(t)}>{t}</button>)}</div>
          {tab === 'Exceptions' && <Exceptions run={run} onOpen={setDetail} />}
          {tab === 'Suppliers' && <Suppliers run={run} />}
          {tab === 'Days' && <Days run={run} />}
          {tab === 'Stock' && <Stock run={run} />}
          {tab === 'Tax' && <Tax run={run} />}
          {tab === 'History' && <History run={run} />}
        </>
      )}
      {unlock !== null && (
        <Modal title="Unlock audit period" centered onClose={() => setUnlock(null)}>
          <p>Back-dated changes will be allowed again. Enter the reason. It is saved in the audit trail.</p>
          <textarea rows={3} style={{ width: '100%' }} value={unlock} onChange={(e) => setUnlock(e.target.value)} />
          <div className="row" style={{ justifyContent: 'flex-end', marginTop: 12 }}>
            <button className="btn ghost" onClick={() => setUnlock(null)}>Cancel</button>
            <button className="btn danger" disabled={unlock.trim().length < 5 || busy} onClick={async () => { await act('unlock', { reason: unlock }); setUnlock(null); }}>Unlock</button>
          </div>
        </Modal>
      )}
      {detail && <SourceModal ex={detail} onClose={() => setDetail(null)} />}
    </div>
  );
}

function Pager({ page, setPage, total, size }) {
  const pages = Math.max(1, Math.ceil(total / size));
  return (
    <div className="row pager" style={{ justifyContent: 'center', marginTop: 10 }}>
      <button className="btn ghost sm" disabled={page === 0} onClick={() => setPage(page - 1)}>Previous</button>
      <span className="muted">Page {page + 1} of {pages} · {total} rows</span>
      <button className="btn ghost sm" disabled={page + 1 >= pages} onClick={() => setPage(page + 1)}>Next</button>
    </div>
  );
}

const CATEGORY_LABELS = {};

function Exceptions({ run, onOpen }) {
  const [severity, setSeverity] = useState('');
  const [q, setQ] = useState('');
  const [supplierId, setSupplierId] = useState('');
  const [page, setPage] = useState(0);
  const [data, setData] = useState({ content: [], totalElements: 0 });
  useEffect(() => { setPage(0); }, [severity, q, supplierId]);
  useEffect(() => {
    let live = true;
    api.get(`/audit-runs/${run.id}/exceptions`, { params: { severity, q, supplierId, page, size: 50 } })
      .then((r) => { if (live) setData(r.data); }).catch(() => {});
    return () => { live = false; };
  }, [run.id, run.completedAt, severity, q, supplierId, page]);
  return (
    <div>
      <div className="au-flt">
        <select value={severity} onChange={(e) => setSeverity(e.target.value)}>
          <option value="">All severities</option><option value="HIGH">High</option><option value="MEDIUM">Medium</option><option value="LOW">Low</option>
        </select>
        <select value={supplierId} onChange={(e) => setSupplierId(e.target.value)}>
          <option value="">All suppliers</option>
          {(run.suppliers || []).filter((x) => x.supplierId).map((x) => <option key={x.supplierId} value={x.supplierId}>{x.name}</option>)}
        </select>
        <input placeholder="Search bill, invoice or text" value={q} onChange={(e) => setQ(e.target.value)} style={{ minWidth: 240 }} />
      </div>
      {data.content.length === 0 && <div className="empty">No exceptions match.</div>}
      {data.content.map((e) => (
        <div key={e.id} className="au-item">
          <span className={`au-sev ${e.severity}`}>{e.severity}</span>
          <div><strong>{CATEGORY_LABELS[e.category] || e.category.replace(/_/g, ' ').toLowerCase()}</strong><br /><small>{e.supplierName || ''}</small></div>
          <div>{e.message}<br /><small>{e.refNo} {e.date ? `· ${date(e.date)}` : ''}</small></div>
          <div style={{ textAlign: 'right' }}>{e.amount != null ? money(e.amount) : ''}</div>
          <div style={{ textAlign: 'right' }}>{(e.refType === 'GRN' || e.refType === 'SALE') && <button className="btn ghost sm" onClick={() => onOpen(e)}>Open bill</button>}</div>
        </div>
      ))}
      <Pager page={page} setPage={setPage} total={data.totalElements || 0} size={50} />
    </div>
  );
}

function Suppliers({ run }) {
  const rows = run.suppliers || [];
  return (
    <table className="tbl">
      <thead><tr><th>Supplier</th><th>Opening</th><th>Purchases</th><th>Returns</th><th>Paid</th><th>Closing</th><th>Overdue</th><th>Exceptions</th><th>Expired stock</th><th>Near expiry</th></tr></thead>
      <tbody>
        {rows.map((x) => (
          <tr key={x.supplierId || 'none'}><td>{x.name}<br /><small className="muted">{x.invoices} invoices</small></td>
            <td>{money(x.openingBalance)}</td><td>{money(x.purchases)}</td><td>{money(x.returns)}</td><td>{money(x.payments)}</td>
            <td><strong>{money(x.closingBalance)}</strong></td><td>{money(x.overdue)}</td><td>{x.exceptions}</td><td>{money(x.expiredStockValue)}</td><td>{money(x.nearExpiryStockValue)}</td></tr>
        ))}
        {rows.length === 0 && <tr><td colSpan={10} className="muted">No supplier activity in this period.</td></tr>}
      </tbody>
    </table>
  );
}

function Days({ run }) {
  const rows = (run.days || []).filter((d) => d.bills || d.cancelled || d.exceptions || d.salesReturns > 0);
  return (
    <table className="tbl">
      <thead><tr><th>Date</th><th>Bills</th><th>Sales</th><th>Cash</th><th>UPI</th><th>Card</th><th>Credit</th><th>Returns</th><th>Cancelled</th><th>Exceptions</th></tr></thead>
      <tbody>
        {rows.map((d) => (
          <tr key={d.date}><td>{date(d.date)}</td><td>{d.bills}</td><td><strong>{money(d.sales)}</strong></td><td>{money(d.cash)}</td><td>{money(d.upi)}</td>
            <td>{money(d.card)}</td><td>{money(d.credit)}</td><td>{money(d.salesReturns)}</td><td>{d.cancelled}</td><td>{d.exceptions}</td></tr>
        ))}
        {rows.length === 0 && <tr><td colSpan={10} className="muted">No sales in this period.</td></tr>}
      </tbody>
    </table>
  );
}

function Stock({ run }) {
  const [only, setOnly] = useState(true);
  const [q, setQ] = useState('');
  const [page, setPage] = useState(0);
  const [data, setData] = useState({ content: [], totalElements: 0 });
  useEffect(() => { setPage(0); }, [only, q]);
  useEffect(() => {
    api.get(`/audit-runs/${run.id}/stock`, { params: { onlyVariance: only, q, page, size: 50 } }).then((r) => setData(r.data)).catch(() => {});
  }, [run.id, run.completedAt, only, q, page]);
  return (
    <div>
      <div className="au-flt">
        <label><input type="checkbox" checked={only} onChange={(e) => setOnly(e.target.checked)} /> Show only batches with a difference</label>
        <input placeholder="Search medicine" value={q} onChange={(e) => setQ(e.target.value)} />
      </div>
      <p className="muted">Expected closing = opening + purchases - purchase returns - sales + sales returns ± adjustments.</p>
      <table className="tbl">
        <thead><tr><th>Medicine</th><th>Opening</th><th>Bought</th><th>Returned</th><th>Sold</th><th>Sales ret.</th><th>Adjust</th><th>Expected</th><th>System</th><th>Diff</th><th>Counted</th><th>Value</th></tr></thead>
        <tbody>
          {data.content.map((l) => (
            <tr key={l.id}><td>{l.medicineName}<br /><small className="muted">{l.batchNo}</small></td><td>{l.opening}</td><td>{l.purchases}</td><td>{l.purchaseReturns}</td>
              <td>{l.sales}</td><td>{l.salesReturns}</td><td>{l.adjustments}</td><td>{l.expected}</td><td>{l.system}</td>
              <td><strong style={{ color: l.variance ? '#b3261e' : undefined }}>{l.variance}</strong></td>
              <td>{l.physical ?? ''}{l.physicalVariance ? ` (${l.physicalVariance > 0 ? '+' : ''}${l.physicalVariance})` : ''}</td><td>{money(l.varianceValue)}</td></tr>
          ))}
          {data.content.length === 0 && <tr><td colSpan={12} className="muted">Nothing to show.</td></tr>}
        </tbody>
      </table>
      <Pager page={page} setPage={setPage} total={data.totalElements || 0} size={50} />
    </div>
  );
}

function Tax({ run }) {
  const t = run.tax;
  if (!t) return null;
  const rowsData = [['CGST', t.inputCgst, t.outputCgst], ['SGST', t.inputSgst, t.outputSgst], ['IGST', t.inputIgst, t.outputIgst]];
  return (
    <table className="tbl" style={{ maxWidth: 640 }}>
      <thead><tr><th>GST</th><th>Input (purchases)</th><th>Output (sales)</th></tr></thead>
      <tbody>
        {rowsData.map(([n, a, b]) => <tr key={n}><td>{n}</td><td>{money(a)}</td><td>{money(b)}</td></tr>)}
        <tr><td>Less: GST on returns</td><td>{money(t.purchaseReturnGst)}</td><td>{money(t.salesReturnGst)}</td></tr>
        <tr><td><strong>Net</strong></td><td><strong>{money(t.inputTotal)}</strong></td><td><strong>{money(t.outputTotal)}</strong></td></tr>
        <tr><td><strong>GST payable (output minus input)</strong></td><td /><td><strong>{money(t.netPayable)}</strong></td></tr>
      </tbody>
    </table>
  );
}

function History({ run }) {
  return (
    <ul className="au-trail" style={{ listStyle: 'none', padding: 0 }}>
      {[...(run.trail || [])].reverse().map((t, i) => (
        <li key={i}><strong>{t.action}</strong> by {t.user} · {dateTime(t.at)}{t.note ? ` · ${t.note}` : ''}</li>
      ))}
    </ul>
  );
}

function SourceModal({ ex, onClose }) {
  const [data, setData] = useState(null);
  const [error, setError] = useState('');
  useEffect(() => {
    if (ex.refType === 'GRN') {
      api.get(`/purchases/${ex.refId}`).then((r) => setData(r.data)).catch((e) => setError(errMsg(e)));
    } else {
      const day = ex.date;
      api.get('/sales', { params: { from: day, to: day, limit: 200 } })
        .then((r) => setData((r.data || []).find((s) => s.id === ex.refId) || null))
        .catch((e) => setError(errMsg(e)));
    }
  }, [ex]);
  return (
    <Modal title={ex.refType === 'GRN' ? `Supplier invoice ${ex.refNo || ''}` : `Bill ${ex.refNo || ''}`} wide scrollable onClose={onClose}>
      {error && <div className="err">{error}</div>}
      {!data && !error && <div className="muted">Loading</div>}
      {data && (
        <>
          <p className="muted">{ex.message}</p>
          {ex.refType === 'GRN' ? (
            <>
              <p><strong>{data.supplierName}</strong> · invoice date {date(data.invoiceDate)} · total {money(data.total)} · paid {money(data.amountPaid)}</p>
              <table className="tbl"><thead><tr><th>Medicine</th><th>Batch</th><th>Expiry</th><th>Qty</th><th>Rate</th><th>MRP</th><th>GST</th><th>Total</th></tr></thead>
                <tbody>{(data.items || []).map((i, n) => <tr key={n}><td>{i.medicineName}</td><td>{i.batchNo}</td><td>{date(i.expiryDate)}</td><td>{i.qty}{i.freeQty ? ` + ${i.freeQty} free` : ''}</td><td>{money(i.rate)}</td><td>{money(i.mrp)}</td><td>{i.gstPercent}%</td><td>{money(i.lineTotal)}</td></tr>)}</tbody></table>
            </>
          ) : (
            <>
              <p><strong>{data.invoiceNo}</strong> · {dateTime(data.invoiceDate)} · {data.paymentMode} · status {data.status} · total {money(data.grandTotal)}{data.customerName ? ` · ${data.customerName}` : ''}</p>
              <table className="tbl"><thead><tr><th>Medicine</th><th>Batch</th><th>Expiry</th><th>Qty</th><th>Price</th><th>Disc.</th><th>Total</th></tr></thead>
                <tbody>{(data.items || []).map((i, n) => <tr key={n}><td>{i.name}</td><td>{i.batchNo}</td><td>{date(i.expiryDate)}</td><td>{i.qty}</td><td>{money(i.unitPrice)}</td><td>{i.discountPercent ?? 0}%</td><td>{money(i.total)}</td></tr>)}</tbody></table>
            </>
          )}
        </>
      )}
    </Modal>
  );
}

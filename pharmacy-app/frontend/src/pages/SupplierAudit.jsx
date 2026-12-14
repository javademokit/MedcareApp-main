import { useEffect, useState } from 'react';
import api, { errMsg } from '../api';
import { date, money } from '../fmt';
import { Empty, Modal } from '../components/ui';

const today = () => {
  const now = new Date();
  return `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}-${String(now.getDate()).padStart(2, '0')}`;
};

export default function SupplierAudit() {
  const [suppliers, setSuppliers] = useState([]);
  const [supplierId, setSupplierId] = useState('');
  const [from, setFrom] = useState('');
  const [to, setTo] = useState('');
  const [invoiceSearch, setInvoiceSearch] = useState('');
  const [page, setPage] = useState(0);
  const [report, setReport] = useState(null);
  const [detail, setDetail] = useState(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState('');
  const pageSize = 50;

  useEffect(() => {
    api.get('/suppliers').then(({ data }) => setSuppliers(data || []))
      .catch((requestError) => setError(errMsg(requestError)));
  }, []);

  useEffect(() => {
    let active = true;
    setLoading(true);
    setError('');
    const params = { page, pageSize, sort: 'invoiceDate', direction: 'desc' };
    if (supplierId) params.supplierId = supplierId;
    if (from) params.from = from;
    if (to) params.to = to;
    if (invoiceSearch.trim()) params.q = invoiceSearch.trim();
    api.get('/purchases', { params })
      .then(({ data }) => { if (active) setReport(data); })
      .catch((requestError) => { if (active) setError(errMsg(requestError)); })
      .finally(() => { if (active) setLoading(false); });
    return () => { active = false; };
  }, [supplierId, from, to, invoiceSearch, page]);

  const openInvoice = async (purchase) => {
    setError('');
    try {
      const { data } = await api.get(`/purchases/${purchase.id}`);
      setDetail(data);
    } catch (requestError) {
      setError(errMsg(requestError));
    }
  };

  const clearFilters = () => {
    setSupplierId('');
    setFrom('');
    setTo('');
    setInvoiceSearch('');
    setPage(0);
  };
  const purchases = report?.purchases || [];
  const pages = Math.max(1, Math.ceil((report?.total || 0) / pageSize));

  return (
    <div className="supplier-audit-page">
      <div className="head">
        <div>
          <h1>Supplier invoice audit</h1>
          <p className="import-help">Review supplier invoices individually. Each bill and its line costs stay listed against its own invoice.</p>
        </div>
      </div>
      {error && <div className="alert err" role="alert">{error}</div>}

      <section className="panel">
        <div className="grid2 supplier-audit-filters">
          <label className="f">Supplier<select value={supplierId} onChange={(event) => { setSupplierId(event.target.value); setPage(0); }}>
            <option value="">All suppliers</option>
            {suppliers.map((supplier) => <option key={supplier.id} value={supplier.id}>{supplier.name}{supplier.gstin ? ` · ${supplier.gstin}` : ''}</option>)}
          </select></label>
          <label className="f">Invoice number<input value={invoiceSearch} onChange={(event) => { setInvoiceSearch(event.target.value); setPage(0); }} placeholder="Search invoice number" /></label>
          <label className="f">From<input type="date" value={from} max={to || undefined} onChange={(event) => { setFrom(event.target.value); setPage(0); }} /></label>
          <label className="f">To<input type="date" value={to} min={from || undefined} max={today()} onChange={(event) => { setTo(event.target.value); setPage(0); }} /></label>
          <div className="supplier-audit-filter-action"><button type="button" className="btn ghost sm" onClick={clearFilters}>Clear filters</button></div>
        </div>
      </section>

      <section className="panel">
        <div className="head"><h2>Invoices</h2><small>{loading ? 'Loading invoices…' : `Page ${page + 1} of ${pages}`}</small></div>
        <div className="scroll">
          <table className="tbl">
            <thead><tr><th>Invoice date</th><th>Supplier</th><th>Invoice no.</th><th className="num">Items</th><th className="num">Invoice bill</th><th className="num">Paid</th><th className="num">Due</th><th>Payment</th><th>Invoice status</th><th>Stock</th><th /></tr></thead>
            <tbody>{purchases.map((purchase) => (
              <tr key={purchase.id}>
                <td>{date(purchase.invoiceDate || purchase.receivedDate || purchase.createdAt)}</td>
                <td>{purchase.supplierName || '—'}</td>
                <td>{purchase.supplierInvoiceNo || '—'}</td>
                <td className="num">{purchase.items?.length || 0}</td>
                <td className="num">{money(purchase.total)}</td>
                <td className="num">{money(purchase.amountPaid)}</td>
                <td className="num">{money(purchase.balanceDue ?? Math.max(0, Number(purchase.total || 0) - Number(purchase.amountPaid || 0)))}</td>
                <td>{purchase.paymentStatus || '—'}</td><td>{purchase.status || '—'}</td>
                <td>{purchase.stockReceived === true ? 'Received' : purchase.stockReceived === false ? 'Not received' : '—'}</td>
                <td><button type="button" className="link" onClick={() => openInvoice(purchase)}>View invoice</button></td>
              </tr>
            ))}</tbody>
          </table>
          {!loading && purchases.length === 0 && <Empty>No supplier invoices match these filters.</Empty>}
        </div>
        <div className="row pagination">
          <span>{report?.total ? `Showing ${page * pageSize + 1}–${Math.min((page + 1) * pageSize, report.total)} of ${report.total}` : 'No invoices'}</span>
          <button type="button" className="btn ghost sm" disabled={page === 0 || loading} onClick={() => setPage(page - 1)}>Previous</button>
          <button type="button" className="btn ghost sm" disabled={(page + 1) * pageSize >= (report?.total || 0) || loading} onClick={() => setPage(page + 1)}>Next</button>
        </div>
      </section>

      {detail?.purchase && <Modal title={`Supplier invoice ${detail.purchase.supplierInvoiceNo || ''}`} wide scrollable onClose={() => setDetail(null)}>
        <p><b>{detail.purchase.supplierName}</b> · {date(detail.purchase.invoiceDate || detail.purchase.receivedDate)} · {detail.purchase.paymentStatus}</p>
        <div className="scroll">
          <table className="tbl">
            <thead><tr><th>Medicine</th><th>Batch</th><th>Expiry</th><th className="num">Qty</th><th className="num">Purchase cost</th><th className="num">Line total</th></tr></thead>
            <tbody>{(detail.purchase.items || []).map((item, index) => (
              <tr key={`${item.batchNo}-${index}`}><td>{item.medicineName || item.supplierItemName || '—'}</td><td>{item.batchNo || '—'}</td>
                <td>{date(item.expiryDate)}</td><td className="num">{Number(item.packs ?? item.qty ?? 0)} + {Number(item.freePacks ?? item.freeQty ?? 0)} free</td>
                <td className="num">{money(item.effectiveUnitCost ?? item.purchaseRate ?? item.rate)}</td><td className="num">{money(item.lineTotal)}</td></tr>
            ))}</tbody>
            <tfoot><tr><th colSpan="5" className="num">Invoice bill</th><th className="num">{money(detail.purchase.total)}</th></tr></tfoot>
          </table>
        </div>
        <p>Paid {money(detail.purchase.amountPaid)} · Due {money(detail.purchase.balanceDue ?? Math.max(0, Number(detail.purchase.total || 0) - Number(detail.purchase.amountPaid || 0)))}</p>
      </Modal>}
    </div>
  );
}

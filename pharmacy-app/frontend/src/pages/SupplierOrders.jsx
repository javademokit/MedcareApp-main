import { useEffect, useState } from 'react';
import { useSearchParams } from 'react-router-dom';
import api, { errMsg } from '../api';
import { useAuth } from '../auth';
import { date, money } from '../fmt';
import { Empty } from '../components/ui';

const initialFilters = (searchParams) => ({
  supplierId: searchParams.get('supplierId') || '',
  from: '',
  to: '',
  q: '',
  page: 0,
  pageSize: 25,
});

function Chart({ title, description, entries, period }) {
  const visibleEntries = period === 'day' ? entries.slice(-14) : entries.slice(-12);
  const maxUnits = Math.max(1, ...visibleEntries.map((entry) => entry.units));
  const label = (entry) => {
    const value = period === 'day' ? entry.date : `${entry.month}-01`;
    return new Date(`${value}T00:00:00`).toLocaleDateString('en-IN', period === 'day'
      ? { day: '2-digit', month: 'short' }
      : { month: 'short', year: '2-digit' });
  };

  return (
    <section className="report-card supplier-order-report-card">
      <div className="report-heading">
        <div><h2>{title}</h2><span>{description}</span></div>
      </div>
      {visibleEntries.length ? (
        <div className="supplier-order-chart">
          {visibleEntries.map((entry) => {
            const height = Math.max(4, (entry.units / maxUnits) * 100);
            return (
              <div className="supplier-order-chart-item" key={period === 'day' ? entry.date : entry.month}
                title={`${entry.units.toLocaleString('en-IN')} units · ${entry.medicineLines} medicine lines · ${money(entry.value)} · ${entry.invoices} invoices`}>
                <strong>{entry.units.toLocaleString('en-IN')}</strong>
                <div className="supplier-order-chart-track" aria-hidden="true">
                  <div style={{ height: `${height}%` }} />
                </div>
                <span>{label(entry)}</span>
              </div>
            );
          })}
        </div>
      ) : <Empty>No received purchases in this period.</Empty>}
    </section>
  );
}

export default function SupplierOrders() {
  const { hasRole } = useAuth();
  const [searchParams, setSearchParams] = useSearchParams();
  const [filters, setFilters] = useState(() => initialFilters(searchParams));
  const [draft, setDraft] = useState(() => initialFilters(searchParams));
  const [report, setReport] = useState(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');

  useEffect(() => {
    let cancelled = false;
    setLoading(true);
    setError('');
    api.get('/supplier-orders', {
      params: {
        ...filters,
        supplierId: filters.supplierId || undefined,
        from: filters.from || undefined,
        to: filters.to || undefined,
        q: filters.q.trim() || undefined,
      },
    }).then(({ data }) => {
      if (!cancelled) setReport(data);
    }).catch((requestError) => {
      if (!cancelled) {
        setError(errMsg(requestError));
        setReport(null);
      }
    }).finally(() => {
      if (!cancelled) setLoading(false);
    });
    return () => { cancelled = true; };
  }, [filters]);

  const setDraftField = (field) => (event) => {
    setDraft((current) => ({ ...current, [field]: event.target.value }));
  };

  const applyFilters = (event) => {
    event.preventDefault();
    setFilters((current) => ({ ...current, ...draft, page: 0 }));
    if (draft.supplierId) setSearchParams({ supplierId: draft.supplierId });
    else setSearchParams({});
  };

  const clearFilters = () => {
    const cleared = { ...initialFilters(new URLSearchParams()), pageSize: filters.pageSize };
    setDraft(cleared);
    setFilters(cleared);
    setSearchParams({});
  };

  const page = report?.page || 0;
  const pageSize = report?.pageSize || filters.pageSize;
  const total = report?.total || 0;
  const firstItem = total ? page * pageSize + 1 : 0;
  const lastItem = Math.min((page + 1) * pageSize, total);

  if (!hasRole('ADMIN', 'MANAGER', 'STOREKEEPER', 'AUDITOR')) return null;

  return (
    <>
      <div className="head">
        <div>
          <h1>View Supplier Medicines</h1>
          <p className="import-help">Received purchase invoices and their medicine lines, grouped by supplier.</p>
        </div>
      </div>
      {error && <div className="alert err" role="alert">{error}</div>}

      <section className="panel supplier-order-filter-panel">
        <form className="row purchase-filters supplier-order-filters" onSubmit={applyFilters}>
          <label className="f supplier-order-supplier-filter">Supplier
            <select value={draft.supplierId} onChange={setDraftField('supplierId')}>
              <option value="">All suppliers</option>
              {(report?.suppliers || []).map((supplier) => (
                <option key={supplier.id} value={supplier.id}>{supplier.name}{supplier.gstin ? ` · ${supplier.gstin}` : ''}</option>
              ))}
            </select>
          </label>
          <label className="f">From date
            <input type="date" value={draft.from} onChange={setDraftField('from')} />
          </label>
          <label className="f">To date
            <input type="date" value={draft.to} onChange={setDraftField('to')} />
          </label>
          <label className="f supplier-order-search">Search
            <input value={draft.q} onChange={setDraftField('q')} placeholder="Supplier, invoice, medicine, code, batch" />
          </label>
          <button className="btn" type="submit">Apply filters</button>
          <button className="btn ghost" type="button" onClick={clearFilters}>Clear</button>
        </form>
      </section>

      {report && (
        <>
          <section className="ledger supplier-order-ledger">
            <div><span>Invoices</span><b>{report.totalInvoices.toLocaleString('en-IN')}</b></div>
            <div><span>Unique medicines</span><b>{report.totalMedicines.toLocaleString('en-IN')}</b></div>
            <div><span>Stock units received</span><b>{report.totalUnits.toLocaleString('en-IN')}</b></div>
            <div><span>Purchase value</span><b>{money(report.totalValue)}</b></div>
          </section>

          <div className="grid2 report-grid">
            <Chart title="Daily purchases" description="Units received · latest 14 purchase days" entries={report.daily} period="day" />
            <Chart title="Monthly purchases" description="Units received · latest 12 purchase months" entries={report.monthly} period="month" />
          </div>

          <section className="panel supplier-order-list">
            <div className="supplier-order-list-heading">
              <div>
                <h2>Imported medicine lines</h2>
                <span>{report.totalLines.toLocaleString('en-IN')} lines across {report.totalInvoices.toLocaleString('en-IN')} active invoices</span>
              </div>
              <label className="f supplier-order-page-size">Rows
                <select value={filters.pageSize} onChange={(event) => {
                  const pageSizeValue = Number(event.target.value);
                  setDraft((current) => ({ ...current, pageSize: pageSizeValue }));
                  setFilters((current) => ({ ...current, pageSize: pageSizeValue, page: 0 }));
                }}>
                  {[25, 50, 100].map((size) => <option key={size} value={size}>{size}</option>)}
                </select>
              </label>
            </div>
            {loading ? <div className="empty">Loading supplier orders...</div> : (
              <>
                <div className="scroll">
                  <table className="tbl supplier-order-table">
                    <thead>
                      <tr>
                        <th>Supplier / GSTIN</th><th>Invoice no.</th><th>Invoice date</th>
                        <th>Medicine</th><th>Code / barcode</th><th>Batch no.</th>
                        <th>Mfg. date</th><th>Expiry date</th><th className="num">Quantity + free</th>
                        <th className="num">Purchase rate</th><th className="num">MRP</th>
                        <th className="num">GST %</th><th className="num">Discount %</th>
                        <th className="num">Taxable</th><th className="num">Tax</th><th className="num">Line total</th>
                      </tr>
                    </thead>
                    <tbody>
                      {report.items.map((item, index) => (
                        <tr key={`${item.invoiceId}-${item.batchNo || item.medicineId}-${index}`}>
                          <td>{item.supplierName || '—'}<small className="supplier-order-subtext">{item.supplierGstin || 'GSTIN not recorded'}</small></td>
                          <td>{item.invoiceNo || '—'}</td>
                          <td>{date(item.invoiceDate) || '—'}</td>
                          <td>{item.medicineName || '—'}</td>
                          <td>{item.medicineCode || '—'}</td>
                          <td>{item.batchNo || '—'}</td>
                          <td>{date(item.mfgDate) || '—'}</td>
                          <td>{date(item.expiryDate) || '—'}</td>
                          <td className="num">{item.qty.toLocaleString('en-IN')} {item.quantityUnit === 'PACK' ? 'packs' : 'units'}
                            {item.freeQty > 0 && <small className="supplier-order-subtext">+ {item.freeQty.toLocaleString('en-IN')} free</small>}
                            <small className="supplier-order-subtext">{item.quantityUnit === 'PACK' ? `1 pack = ${item.unitsPerPack} units` : 'Base units'}</small>
                          </td>
                          <td className="num">{money(item.purchaseRate)}<small className="supplier-order-subtext">/{item.quantityUnit === 'PACK' ? 'pack' : 'unit'}</small></td>
                          <td className="num">{money(item.mrp)}<small className="supplier-order-subtext">/{item.quantityUnit === 'PACK' ? 'pack' : 'unit'}</small></td>
                          <td className="num">{Number(item.gstPercent).toLocaleString('en-IN')}%</td>
                          <td className="num">{Number(item.discountPercent).toLocaleString('en-IN')}%</td>
                          <td className="num">{money(item.lineTaxableAmount)}</td>
                          <td className="num">{money(item.lineTaxAmount)}</td>
                          <td className="num">{money(item.lineTotal)}</td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                  {!report.items.length && <Empty>{loading ? 'Loading supplier orders...' : 'No purchase lines match these filters.'}</Empty>}
                </div>
                <div className="row pagination">
                  <span>{total ? `Showing ${firstItem}-${lastItem} of ${total} medicine lines` : 'No medicine lines'}</span>
                  <button className="btn ghost sm" disabled={page <= 0 || loading}
                    onClick={() => setFilters((current) => ({ ...current, page: Math.max(0, current.page - 1) }))}>Previous</button>
                  <button className="btn ghost sm" disabled={(page + 1) * pageSize >= total || loading}
                    onClick={() => setFilters((current) => ({ ...current, page: current.page + 1 }))}>Next</button>
                </div>
              </>
            )}
            <p className="report-footnote">Charts count received quantities in base stock units and include free units. The medicine code/barcode is from the current medicine catalogue; historical imported codes were not stored on invoice lines.</p>
          </section>
        </>
      )}
      {!report && loading && <div className="empty">Loading supplier orders...</div>}
    </>
  );
}

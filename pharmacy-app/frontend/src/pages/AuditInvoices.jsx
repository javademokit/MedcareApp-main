import { useEffect, useState } from 'react';
import api, { errMsg } from '../api';
import { date, dateTime, money } from '../fmt';
import { Empty } from '../components/ui';
import Invoice from '../components/Invoice';
import PoweredBy from '../components/PoweredBy';

const localToday = () => {
  const now = new Date();
  return `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}-${String(now.getDate()).padStart(2, '0')}`;
};

const invoiceStatus = (status) => status === 'COMPLETED' ? 'Completed' : status === 'CANCELLED' ? 'Cancelled' : status;

export default function AuditInvoices() {
  const [day, setDay] = useState(localToday);
  const [report, setReport] = useState(null);
  const [selectedIds, setSelectedIds] = useState(new Set());
  const [openInvoice, setOpenInvoice] = useState(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState('');
  const invoices = report?.invoices || [];
  const selectedInvoices = invoices.filter(({ invoice }) => selectedIds.has(invoice.id));
  const selectedSales = selectedInvoices
    .filter(({ invoice }) => invoice.status === 'COMPLETED')
    .reduce((total, { invoice }) => total + Math.round(Number(invoice.grandTotal || 0) * 100), 0) / 100;

  useEffect(() => {
    let active = true;
    setReport(null);
    setSelectedIds(new Set());
    setError('');
    if (!day) {
      setLoading(false);
      return () => { active = false; };
    }
    setLoading(true);
    api.get('/sales/audit', { params: { date: day } })
      .then(({ data }) => {
        if (!active) return;
        setReport(data);
        setSelectedIds(new Set(data.invoices.map(({ invoice }) => invoice.id)));
      })
      .catch((requestError) => { if (active) setError(errMsg(requestError)); })
      .finally(() => { if (active) setLoading(false); });
    return () => { active = false; };
  }, [day]);

  const toggleInvoice = (id) => {
    setSelectedIds((current) => {
      const next = new Set(current);
      if (next.has(id)) next.delete(id);
      else next.add(id);
      return next;
    });
  };
  const selectAll = () => setSelectedIds(new Set(invoices.map(({ invoice }) => invoice.id)));
  const clearSelection = () => setSelectedIds(new Set());

  return (
    <>
      <div className="audit-page no-print">
        <div className="head">
          <div>
            <h1>Sales audit</h1>
            <p className="import-help">Review, select, and print invoices with their audit log for the active branch.</p>
          </div>
          <label className="f">Invoice date
            <input type="date" value={day} onChange={(event) => setDay(event.target.value)} />
          </label>
        </div>
        {error && <div className="alert err" role="alert">{error}</div>}
        {loading && <div className="empty">Loading invoice audit...</div>}
        {report && !loading && (
          <>
            <div className="audit-summary">
              <div className="report-card"><span>Sales for {date(report.date)}</span><b>{money(report.totalSales)}</b><small>Completed invoices only</small></div>
              <div className="report-card"><span>Invoices</span><b>{report.invoiceCount}</b><small>{report.completedCount} completed · {report.cancelledCount} cancelled</small></div>
              <div className="report-card"><span>Selected to print</span><b>{selectedInvoices.length}</b><small>{money(selectedSales)} completed sales</small></div>
            </div>
            <section className="panel">
              <div className="head audit-invoice-actions">
                <h2>Daily invoices</h2>
                <div className="row">
                  <button className="btn ghost sm" onClick={selectAll} disabled={!invoices.length}>Select all</button>
                  <button className="btn ghost sm" onClick={clearSelection} disabled={!selectedIds.size}>Clear</button>
                  <button className="btn" onClick={() => window.print()} disabled={!selectedInvoices.length}>Print selected</button>
                </div>
              </div>
              <p className="import-help">Invoices are selected by default. Clear the selection, then select one invoice to print its full audit report, or choose any group. Printed reports include line items, payment/tax totals, and invoice audit events.</p>
              <div className="scroll">
                <table className="tbl">
                  <thead><tr><th>Select</th><th>Invoice</th><th>Time</th><th>Customer</th><th>Payment</th><th>Created by</th><th className="num">Total</th><th>Status</th><th>Audit entries</th><th /></tr></thead>
                  <tbody>
                    {invoices.map(({ invoice, auditLogs }) => (
                      <tr key={invoice.id}>
                        <td><input type="checkbox" aria-label={`Select invoice ${invoice.invoiceNo}`}
                          checked={selectedIds.has(invoice.id)} onChange={() => toggleInvoice(invoice.id)} /></td>
                        <td>{invoice.invoiceNo}</td><td>{dateTime(invoice.invoiceDate)}</td>
                        <td>{invoice.customerName || 'Walk-in'}</td><td>{invoice.paymentMode || '—'}</td>
                        <td>{invoice.createdBy || '—'}</td><td className="num">{money(invoice.grandTotal)}</td>
                        <td><span className={`badge ${invoice.status}`}>{invoiceStatus(invoice.status)}</span></td>
                        <td className="num">{auditLogs.length}</td>
                        <td><button className="link" onClick={() => setOpenInvoice(invoice)}>Preview invoice</button></td>
                      </tr>
                    ))}
                  </tbody>
                </table>
                {!invoices.length && <Empty>No invoices found for this date and branch.</Empty>}
              </div>
            </section>
          </>
        )}
      </div>
      {!openInvoice && selectedInvoices.length > 0 && (
        <div className="audit-report-print">
          <header className="audit-print-header">
            <h1>Invoice audit report</h1>
            {selectedInvoices[0].invoice.pharmacyName && <h2>{selectedInvoices[0].invoice.pharmacyName}</h2>}
            <p>{selectedInvoices[0].invoice.pharmacyAddress || ''}</p>
            {selectedInvoices[0].invoice.pharmacyGstin && <p>GST registration no.: {selectedInvoices[0].invoice.pharmacyGstin}</p>}
            {selectedInvoices[0].invoice.pharmacyDrugLicenceNo && <p>Drug licence no.: {selectedInvoices[0].invoice.pharmacyDrugLicenceNo}</p>}
            <p>Invoice date: {date(day)} · Printed: {dateTime(new Date().toISOString())}</p>
            <div className="audit-print-totals">
              <b>Sales for the day: {money(report?.totalSales)}</b>
              <span>{report?.completedCount || 0} completed · {report?.cancelledCount || 0} cancelled</span>
              <span>Selected invoices: {selectedInvoices.length} · Selected completed sales: {money(selectedSales)}</span>
            </div>
          </header>
          {selectedInvoices.map(({ invoice, auditLogs }) => (
            <section className="audit-print-invoice" key={invoice.id}>
              <h2>Invoice {invoice.invoiceNo} · {invoiceStatus(invoice.status)}</h2>
              <table className="audit-print-meta">
                <tbody>
                  <tr><th>Date / time</th><td>{dateTime(invoice.invoiceDate)}</td><th>Payment</th><td>{invoice.paymentMode || '—'}</td></tr>
                  <tr><th>Customer</th><td>{invoice.customerName || 'Walk-in'}</td><th>Mobile</th><td>{invoice.customerPhone || '—'}</td></tr>
                  <tr><th>Patient registration</th><td>{invoice.patientRegNo || '—'}</td><th>Patient type / age</th>
                    <td>{invoice.patientType || '—'}{invoice.patientAge == null ? '' : ` / ${invoice.patientAge} years`}</td></tr>
                  <tr><th>Doctor</th><td>{invoice.doctorName || '—'}{invoice.doctorRegNo ? ` (${invoice.doctorRegNo})` : ''}</td>
                    <th>Bill created by</th><td>{invoice.createdBy || '—'}</td></tr>
                  <tr><th>Dispensed by</th><td>{invoice.dispensedBy || invoice.createdBy || '—'}
                    {invoice.pharmacistRegNo ? ` · Reg. ${invoice.pharmacistRegNo}` : ''}</td>
                    <th>Address</th><td>{invoice.customerAddress || '—'}</td></tr>
                  {invoice.status === 'CANCELLED' && <tr><th>Cancelled by</th><td>{invoice.cancelledBy || '—'}</td>
                    <th>Cancellation reason</th><td>{invoice.cancelReason || '—'}</td></tr>}
                </tbody>
              </table>
              <table className="audit-print-lines">
                <thead><tr><th>Medicine</th><th>Schedule</th><th>Batch</th><th>Expiry</th><th>HSN</th><th>Qty</th>
                  <th>MRP</th><th>Discount</th><th>GST</th><th>Line total</th></tr></thead>
                <tbody>
                  {(invoice.items || []).map((line, index) => (
                    <tr key={`${invoice.id}-${index}`}>
                      <td>{line.name}</td><td>{line.schedule || '—'}</td><td>{line.batchNo}</td><td>{date(line.expiryDate)}</td>
                      <td>{line.hsn || '—'}</td><td>{line.qty}</td><td>{money(line.mrp)}</td>
                      <td>{money(line.discountAmount)} ({Number(line.discountPercent || 0).toFixed(2)}%)</td>
                      <td>{Number(line.gstPercent || 0)}%</td><td>{money(line.total)}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
              <p className="audit-print-tax">
                Taxable {money(invoice.taxable)}
                {invoice.interState
                  ? <> · IGST {money(invoice.igst)}</>
                  : <> · CGST {money(invoice.cgst)} · SGST {money(invoice.sgst)}</>}
                {' · '}Round off {money(invoice.roundOff)}
                {' · '}<b>Invoice total {money(invoice.grandTotal)}</b>
              </p>
              <h3>Audit log</h3>
              {auditLogs.length ? (
                <table className="audit-print-logs">
                  <thead><tr><th>Date / time</th><th>User</th><th>Action</th><th>Details</th></tr></thead>
                  <tbody>{auditLogs.map((entry) => (
                    <tr key={entry.id}><td>{dateTime(entry.at)}</td><td>{entry.user || '—'}</td>
                      <td>{entry.action}</td><td>{entry.details || '—'}</td></tr>
                  ))}</tbody>
                </table>
              ) : <p>No audit log entries found for this invoice.</p>}
            </section>
          ))}
          <PoweredBy />
        </div>
      )}
      {openInvoice && <Invoice sale={openInvoice} onClose={() => setOpenInvoice(null)} />}
    </>
  );
}

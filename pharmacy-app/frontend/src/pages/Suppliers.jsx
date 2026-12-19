import { useCallback, useEffect, useState } from 'react';
import { useNavigate, useSearchParams } from 'react-router-dom';
import api, { errMsg } from '../api';
import { useAuth } from '../auth';
import { date, dateTime, money } from '../fmt';
import { Empty, Field, Modal } from '../components/ui';

const emptySupplier = { name: '', gstin: '', drugLicenceNo: '', panCardNo: '', email: '', phone: '', address: '' };

export default function Suppliers() {
  const { hasRole } = useAuth();
  const navigate = useNavigate();
  const [searchParams, setSearchParams] = useSearchParams();
  const requestedSupplierId = searchParams.get('supplierId');
  const canEdit = hasRole('ADMIN', 'MANAGER', 'STOREKEEPER');
  const canDeactivate = hasRole('ADMIN', 'MANAGER');
  const isAdmin = hasRole('ADMIN');
  const [suppliers, setSuppliers] = useState([]);
  const [supplierTotals, setSupplierTotals] = useState({});
  const [search, setSearch] = useState('');
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [formError, setFormError] = useState('');
  const [supplierForm, setSupplierForm] = useState(null);
  const [confirmDuplicate, setConfirmDuplicate] = useState(false);
  const [saving, setSaving] = useState(false);
  const [invoiceSupplier, setInvoiceSupplier] = useState(null);
  const [invoiceResult, setInvoiceResult] = useState(null);
  const [invoicePage, setInvoicePage] = useState(0);
  const [invoiceLoading, setInvoiceLoading] = useState(false);
  const [invoiceError, setInvoiceError] = useState('');
  const [detailTarget, setDetailTarget] = useState(null);
  const [purchaseDetail, setPurchaseDetail] = useState(null);
  const [detailLoading, setDetailLoading] = useState(false);
  const [detailError, setDetailError] = useState('');

  const loadSuppliers = useCallback(async () => {
    setError('');
    try {
      const { data } = await api.get('/suppliers');
      setSuppliers(data);
    } catch (e) {
      setError(errMsg(e));
    } finally {
      setLoading(false);
    }
  }, []);

  const loadTotals = useCallback(async () => {
    try {
      const [allPurchases, importedPurchases] = await Promise.all([
        api.get('/reports/purchases/vendors'),
        api.get('/reports/purchases/vendors/imported'),
      ]);
      const allBySupplier = Object.fromEntries(allPurchases.data.map((vendor) => [vendor.supplierId, vendor]));
      const importedBySupplier = Object.fromEntries(importedPurchases.data.map((vendor) => [vendor.supplierId, vendor]));
      setSupplierTotals(Object.fromEntries(Object.keys(allBySupplier).map((supplierId) => [supplierId, {
        purchased: importedBySupplier[supplierId]?.purchased || 0,
        outstanding: allBySupplier[supplierId]?.outstanding || 0,
      }])));
    } catch (e) {
      setError((current) => current || errMsg(e));
    }
  }, []);

  const loadSupplierInvoices = useCallback(async (supplier, page = 0) => {
    setInvoiceSupplier(supplier);
    setInvoicePage(page);
    setInvoiceLoading(true);
    setInvoiceError('');
    try {
      const { data } = await api.get('/purchases', {
        params: { supplierId: supplier.id, page, pageSize: 100, sort: 'invoiceDate', direction: 'desc' },
      });
      setInvoiceResult(data);
    } catch (e) {
      setInvoiceError(errMsg(e));
      setInvoiceResult(null);
    } finally {
      setInvoiceLoading(false);
    }
  }, []);

  useEffect(() => {
    loadSuppliers();
    loadTotals();
  }, [loadSuppliers, loadTotals]);

  useEffect(() => {
    if (!requestedSupplierId || loading) return;
    const supplier = suppliers.find((item) => item.id === requestedSupplierId);
    if (supplier) loadSupplierInvoices(supplier);
  }, [requestedSupplierId, suppliers, loading, loadSupplierInvoices]);

  if (!hasRole('ADMIN', 'MANAGER', 'STOREKEEPER', 'AUDITOR')) return null;

  const openForm = (supplier = emptySupplier) => {
    setSupplierForm({ ...supplier });
    setFormError('');
    setConfirmDuplicate(false);
  };

  const saveSupplier = async (event, allowDuplicate = false) => {
    event?.preventDefault();
    if (!supplierForm || saving) return;
    setSaving(true);
    setFormError('');
    try {
      const request = {
        name: supplierForm.name,
        gstin: supplierForm.gstin,
        drugLicenceNo: supplierForm.drugLicenceNo,
        panCardNo: supplierForm.panCardNo,
        email: supplierForm.email,
        phone: supplierForm.phone,
        address: supplierForm.address,
        allowDuplicate,
      };
      if (supplierForm.id) await api.put(`/suppliers/${supplierForm.id}`, request);
      else await api.post('/suppliers', request);
      setSupplierForm(null);
      setConfirmDuplicate(false);
      await loadSuppliers();
    } catch (e) {
      const message = errMsg(e);
      setFormError(message);
      setConfirmDuplicate(e.response?.status === 409 && message.includes('Possible duplicate supplier'));
    } finally {
      setSaving(false);
    }
  };

  const deactivateSupplier = async (supplier) => {
    try {
      await api.patch(`/suppliers/${supplier.id}/deactivate`);
      await loadSuppliers();
    } catch (e) {
      setError(errMsg(e));
    }
  };

  const viewInvoices = (supplier) => setSearchParams({ supplierId: supplier.id });

  const closeInvoices = () => {
    setInvoiceSupplier(null);
    setInvoiceResult(null);
    setSearchParams({});
  };

  const openPurchaseDetail = async (purchase) => {
    setDetailTarget(purchase);
    setPurchaseDetail(null);
    setDetailError('');
    setDetailLoading(true);
    try {
      const { data } = await api.get(`/purchases/${purchase.id}`);
      setPurchaseDetail(data);
    } catch (e) {
      setDetailError(errMsg(e));
    } finally {
      setDetailLoading(false);
    }
  };

  const filteredSuppliers = suppliers.filter((supplier) => {
    const query = search.trim().toLowerCase();
    return !query || [supplier.name, supplier.gstin, supplier.phone]
      .some((value) => value?.toLowerCase().includes(query));
  });

  return (
    <>
      <div className="head">
        <div>
          <h1>Supplier list</h1>
          <p className="import-help">Manage supplier records separately from purchase invoices.</p>
        </div>
        <div className="row">
          <button className="btn ghost" onClick={() => navigate('/purchases')}>View purchases</button>
          <button className="btn ghost" onClick={() => navigate('/supplier-orders')}>Supplier order list</button>
          {canEdit && <button className="btn" onClick={() => openForm()}>Add supplier</button>}
        </div>
      </div>
      {error && <div className="alert err" role="alert">{error}</div>}
      <section className="panel">
        <div className="row supplier-filter">
          <label className="f">Search suppliers
            <input value={search} onChange={(event) => setSearch(event.target.value)} placeholder="Name, GSTIN, phone" />
          </label>
        </div>
        {loading ? <div className="empty">Loading suppliers...</div> : (
          <div className="scroll">
            <table className="tbl">
              <thead>
                <tr>
                  <th>Name</th><th>GSTIN</th><th>Drug licence no.</th><th>PAN Card No.</th><th>Email</th><th>Phone</th>
                  <th className="num">Imported stock</th><th className="num">Outstanding</th><th>Address</th><th>Status</th>
                  <th>Actions</th>
                </tr>
              </thead>
              <tbody>
                {filteredSuppliers.map((supplier) => (
                  <tr key={supplier.id}>
                    <td>{supplier.name} {supplier.invalidDetails?.length > 0
                      && <span className="badge invalid" title={supplier.invalidDetails.join(' ')}>Invalid details</span>}</td>
                    <td>{supplier.gstin || '—'}</td>
                    <td>{supplier.drugLicenceNo || '—'}</td>
                    <td>{supplier.panCardNo || '—'}</td>
                    <td>{supplier.email || '—'}</td>
                    <td>{supplier.phone || '—'}</td>
                    <td className="num">{money(supplierTotals[supplier.id]?.purchased || 0)}</td>
                    <td className="num">{money(supplierTotals[supplier.id]?.outstanding || 0)}</td>
                    <td>{supplier.address || '—'}</td>
                    <td><span className={`badge ${supplier.active === false ? 'RECALLED' : 'ACTIVE'}`}>
                      {supplier.active === false ? 'Inactive' : 'Active'}
                    </span></td>
                    <td className="row">
                      <button className="link" onClick={() => viewInvoices(supplier)}>Invoices</button>
                      <button className="link" onClick={() => navigate(`/supplier-orders?supplierId=${encodeURIComponent(supplier.id)}`)}>Orders</button>
                      {canEdit && <button className="link" onClick={() => openForm(supplier)}>Edit</button>}
                      {canDeactivate && supplier.active !== false
                        && <button className="link" onClick={() => deactivateSupplier(supplier)}>Deactivate</button>}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
            {!filteredSuppliers.length && <Empty>{search ? 'No suppliers match this search.' : 'No suppliers added yet.'}</Empty>}
          </div>
        )}
      </section>

      {invoiceSupplier && (
        <section className="panel supplier-invoices">
          <div className="head">
            <div>
              <h2>Invoices · {invoiceSupplier.name}</h2>
              <p className="import-help">Purchase invoices for this supplier in the active branch.</p>
            </div>
            <button className="btn ghost" onClick={closeInvoices}>Close</button>
          </div>
          {invoiceError && <div className="alert err" role="alert">{invoiceError}</div>}
          {invoiceLoading ? <div className="empty">Loading supplier invoices...</div> : invoiceResult && (
            <>
              <div className="scroll">
                <table className="tbl">
                  <thead><tr>
                    <th>Invoice no.</th><th>Date</th><th>Items</th><th>Source</th><th>Status</th>
                    <th>Payment</th><th className="num">Paid</th><th className="num">Outstanding</th><th className="num">Total</th><th />
                  </tr></thead>
                  <tbody>
                    {invoiceResult.purchases.map((purchase) => (
                      <tr key={purchase.id}>
                        <td>{purchase.supplierInvoiceNo}</td>
                        <td>{date(purchase.invoiceDate)}</td>
                        <td>{purchase.items?.length || 0}</td>
                        <td>{purchase.source === 'EXCEL_IMPORT' ? 'Excel import' : 'Manual'}</td>
                        <td>{purchase.status || 'ACTIVE'}</td>
                        <td>{purchase.paymentStatus || 'UNPAID'}</td>
                        <td className="num">{money(purchase.amountPaid)}</td>
                        <td className="num">{money(Math.max(0, Number(purchase.total || 0) - Number(purchase.amountPaid || 0)))}</td>
                        <td className="num">{money(purchase.total)}</td>
                        <td><button className="link" onClick={() => openPurchaseDetail(purchase)}>View details</button></td>
                      </tr>
                    ))}
                  </tbody>
                </table>
                {!invoiceResult.purchases.length && <Empty>No invoices found for this supplier in the active branch.</Empty>}
              </div>
              {invoiceResult.total > invoiceResult.pageSize && (
                <div className="row pager">
                  <span>{invoiceResult.total} invoices · Page {invoicePage + 1} of {Math.ceil(invoiceResult.total / invoiceResult.pageSize)}</span>
                  <button className="btn ghost sm" disabled={invoicePage === 0 || invoiceLoading}
                    onClick={() => loadSupplierInvoices(invoiceSupplier, invoicePage - 1)}>Previous</button>
                  <button className="btn ghost sm" disabled={(invoicePage + 1) * invoiceResult.pageSize >= invoiceResult.total || invoiceLoading}
                    onClick={() => loadSupplierInvoices(invoiceSupplier, invoicePage + 1)}>Next</button>
                </div>
              )}
            </>
          )}
        </section>
      )}

      {supplierForm && (
        <Modal title={supplierForm.id ? 'Edit supplier' : 'Add supplier'} onClose={() => setSupplierForm(null)}>
          {formError && <div className="alert err" role="alert">{formError}</div>}
          <form className="form" onSubmit={(event) => saveSupplier(event)}>
            <Field label="Name" full>
              <input required maxLength={150} value={supplierForm.name}
                onChange={(event) => setSupplierForm({ ...supplierForm, name: event.target.value })} />
            </Field>
            <Field label="GSTIN">
              <input required maxLength={15} value={supplierForm.gstin || ''} placeholder="29ABCDE1234F1Z5"
                onChange={(event) => setSupplierForm({ ...supplierForm, gstin: event.target.value.toUpperCase() })} />
            </Field>
            <Field label="Drug licence no.">
              <input required minLength={5} maxLength={30} value={supplierForm.drugLicenceNo || ''}
                onChange={(event) => setSupplierForm({ ...supplierForm, drugLicenceNo: event.target.value.toUpperCase() })} />
            </Field>
            <Field label="PAN Card No. (optional)">
              <input maxLength={10} pattern="[A-Za-z]{5}[0-9]{4}[A-Za-z]" value={supplierForm.panCardNo || ''}
                placeholder="ABCDE1234F"
                onChange={(event) => setSupplierForm({ ...supplierForm, panCardNo: event.target.value.toUpperCase() })} />
            </Field>
            <Field label="Email">
              <input type="email" maxLength={254} value={supplierForm.email || ''}
                onChange={(event) => setSupplierForm({ ...supplierForm, email: event.target.value })} />
            </Field>
            <Field label="Phone">
              <input type="tel" required maxLength={20} value={supplierForm.phone || ''} placeholder="8095042235"
                onChange={(event) => setSupplierForm({ ...supplierForm, phone: event.target.value })} />
            </Field>
            <Field label="Address" full>
              <input required maxLength={500} value={supplierForm.address || ''}
                onChange={(event) => setSupplierForm({ ...supplierForm, address: event.target.value })} />
            </Field>
            <div className="full row">
              <button className="btn" disabled={saving}>
                {saving ? 'Saving...' : supplierForm.id ? 'Update supplier' : 'Save supplier'}
              </button>
              {isAdmin && confirmDuplicate && (
                <button type="button" className="btn ghost" disabled={saving} onClick={(event) => saveSupplier(event, true)}>
                  Save anyway
                </button>
              )}
            </div>
          </form>
        </Modal>
      )}

      {detailTarget && (
        <Modal title={`Invoice ${purchaseDetail?.purchase?.supplierInvoiceNo || detailTarget.supplierInvoiceNo}`} wide
          onClose={() => { setDetailTarget(null); setPurchaseDetail(null); }}>
          {detailError && <div className="alert err" role="alert">{detailError}</div>}
          {detailLoading && <div className="empty">Loading invoice details...</div>}
          {purchaseDetail?.purchase && (() => {
            const purchase = purchaseDetail.purchase;
            const balance = Math.max(0, Number(purchase.total || 0) - Number(purchase.amountPaid || 0));
            return (
              <>
                <div className="purchase-detail-summary">
                  <p><b>Supplier:</b> {purchase.supplierName} · GSTIN {purchase.supplierGstin || 'Not set'} · Licence {purchase.supplierDrugLicenceNo || 'Not set'} · Email {purchase.supplierEmail || 'Not set'}</p>
                  <p><b>Invoice date:</b> {date(purchase.invoiceDate)} · <b>Received:</b> {date(purchase.receivedDate)} · <b>Due:</b> {date(purchase.dueDate) || 'Not set'}</p>
                  <p><b>Status:</b> {purchase.status || 'ACTIVE'} · <b>Payment:</b> {purchase.paymentStatus || 'UNPAID'} · <b>Source:</b> {purchase.source === 'EXCEL_IMPORT' ? 'Excel import' : 'Manual'}</p>
                  <p><b>Entered by:</b> {purchase.createdBy || 'Not recorded'} · <b>Created:</b> {dateTime(purchase.createdAt) || 'Not recorded'}</p>
                  {purchase.voidReason && <p><b>Voided by:</b> {purchase.voidedBy || 'Not recorded'} · <b>Voided:</b> {dateTime(purchase.voidedAt) || 'Not recorded'} · <b>Reason:</b> {purchase.voidReason}</p>}
                </div>
                <div className="scroll">
                  <table className="tbl">
                    <thead><tr>
                      <th>Medicine</th><th>Batch</th><th>Mfg</th><th>Expiry</th><th>Packs</th><th>Free packs</th>
                      <th>Qty</th><th>Free qty</th><th className="num">PTR/unit</th><th className="num">Rate/pack</th>
                      <th className="num">MRP/pack</th><th className="num">GST</th><th className="num">Discount</th>
                      <th className="num">Taxable</th><th className="num">Tax</th><th className="num">Line total</th>
                    </tr></thead>
                    <tbody>{purchase.items?.map((item) => (
                      <tr key={`${item.medicineId}-${item.batchNo}`}>
                        <td>{item.medicineName}</td><td>{item.batchNo}</td><td>{date(item.mfgDate) || '—'}</td><td>{date(item.expiryDate)}</td>
                        <td>{item.packs}</td><td>{item.freePacks}</td><td>{item.qty}</td><td>{item.freeQty}</td>
                        <td className="num">{money(item.purchaseRate)}</td><td className="num">{money(item.rate)}</td><td className="num">{money(item.mrp)}</td>
                        <td className="num">{Number(item.gstPercent || 0)}%</td><td className="num">{Number(item.discountPercent || 0)}%</td>
                        <td className="num">{money(item.lineTaxableAmount)}</td><td className="num">{money(item.lineTaxAmount)}</td><td className="num">{money(item.lineTotal)}</td>
                      </tr>
                    ))}</tbody>
                  </table>
                </div>
                <div className="purchase-total-preview">
                  <span>Subtotal {money(purchase.subtotal)}</span><span>Discount {money(purchase.discountAmount)}</span>
                  <span>CGST {money(purchase.cgstAmount)}</span><span>SGST {money(purchase.sgstAmount)}</span>
                  <span>IGST {money(purchase.igstAmount)}</span><span>Round off {money(purchase.roundOff)}</span>
                  <b>Total {money(purchase.total)}</b><span>Paid {money(purchase.amountPaid)}</span><b>Balance {money(balance)}</b>
                </div>
                <h3>Payments</h3>
                <div className="scroll">
                  <table className="tbl">
                    <thead><tr><th>Date</th><th>Method</th><th>Reference</th><th>Notes</th><th>Entered by</th><th className="num">Amount</th></tr></thead>
                    <tbody>{purchaseDetail.payments?.map((payment) => (
                      <tr key={payment.id}>
                        <td>{date(payment.paymentDate)}<small>{payment.createdAt ? ` · ${dateTime(payment.createdAt)}` : ''}</small></td><td>{payment.mode}</td><td>{payment.referenceNo || '—'}</td>
                        <td>{payment.notes || '—'}</td><td>{payment.enteredBy}</td><td className="num">{money(payment.amount)}</td>
                      </tr>
                    ))}</tbody>
                  </table>
                  {!purchaseDetail.payments?.length && <Empty>No payments recorded for this invoice.</Empty>}
                </div>
              </>
            );
          })()}
        </Modal>
      )}
    </>
  );
}

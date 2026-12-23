import { useCallback, useEffect, useState } from 'react';
import { useNavigate, useSearchParams } from 'react-router-dom';
import api, { errMsg } from '../api';
import { useAuth } from '../auth';
import { date, dateTime, money } from '../fmt';
import { Empty, Field, MissingExpiry, Modal } from '../components/ui';
import EditBill, { canEditBill, needsExpiry } from '../components/EditBill';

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
  const [confirmAction, setConfirmAction] = useState(null);
  const [confirmBusy, setConfirmBusy] = useState(false);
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
  const [editingBill, setEditingBill] = useState(false);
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

  const deactivateSupplier = (supplier) => setConfirmAction({ supplier, mode: 'deactivate' });
  const activateSupplier = (supplier) => setConfirmAction({ supplier, mode: 'activate' });

  const runConfirmed = async () => {
    const { supplier, mode } = confirmAction;
    setConfirmBusy(true);
    try {
      await api.patch(`/suppliers/${supplier.id}/${mode}`);
      setConfirmAction(null);
      await loadSuppliers();
    } catch (e) {
      setConfirmAction(null);
      setError(errMsg(e));
    } finally {
      setConfirmBusy(false);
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
    setEditingBill(false);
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
          <h1>Supplier Registration</h1>
          <p className="import-help">Manage supplier records separately from purchase invoices.</p>
        </div>
        <div className="row">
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
          <div className="sup-list">
            {filteredSuppliers.length > 0 && (
              <div className="sup-row sup-head" aria-hidden="true">
                <span>Supplier</span><span>Contact</span><span className="num">Bought</span><span className="num">Outstanding</span><span>Address</span><span>Actions</span>
              </div>
            )}
            {filteredSuppliers.map((supplier) => {
              const inactive = supplier.active === false;
              return (
                <div className={`sup-row${inactive ? ' off' : ''}`} key={supplier.id}>
                  <div className="sup-main">
                    <span className="sup-avatar">{(supplier.name || '?').slice(0, 1).toUpperCase()}</span>
                    <div>
                      <div className="sup-title">
                        <strong>{supplier.name}</strong>
                        <span className={`sup-status ${inactive ? 'off' : 'on'}`}>{inactive ? 'Inactive' : 'Active'}</span>
                        {supplier.invalidDetails?.length > 0 && <span className="badge invalid" title={supplier.invalidDetails.join(' ')}>Invalid details</span>}
                      </div>
                      <small>GSTIN {supplier.gstin || '—'} · Licence {supplier.drugLicenceNo || '—'} · PAN {supplier.panCardNo || '—'}</small>
                    </div>
                  </div>
                  <div className="sup-contact" data-label="Contact">
                    <span>{supplier.phone || '—'}</span>
                    <small>{supplier.email || '—'}</small>
                  </div>
                  <div className="num" data-label="Bought">{money(supplierTotals[supplier.id]?.purchased || 0)}</div>
                  <div className="num" data-label="Outstanding">{money(supplierTotals[supplier.id]?.outstanding || 0)}</div>
                  <div className="sup-address" data-label="Address" title={supplier.address || ''}>{supplier.address || '—'}</div>
                  <div className="sup-actions">
                    {canEdit && <button className="link" onClick={() => openForm(supplier)}>Edit</button>}
                    {canDeactivate && !inactive && <button className="link danger" onClick={() => deactivateSupplier(supplier)}>Deactivate</button>}
                    {canDeactivate && inactive && <button className="link" onClick={() => activateSupplier(supplier)}>Activate</button>}
                  </div>
                </div>
              );
            })}
            {!filteredSuppliers.length && <Empty>{search ? 'No suppliers match this search.' : 'No suppliers added yet.'}</Empty>}
          </div>
        )}
      </section>

      {confirmAction && (
        <Modal centered title={confirmAction.mode === 'deactivate' ? 'Deactivate supplier?' : 'Activate supplier?'} onClose={() => !confirmBusy && setConfirmAction(null)}>
          <p style={{ margin: '4px 0 16px' }}>
            {confirmAction.mode === 'deactivate'
              ? <>Are you sure you want to deactivate <b>{confirmAction.supplier.name}</b>? It will no longer be available for new orders or purchases. You can activate it again later.</>
              : <>Activate <b>{confirmAction.supplier.name}</b> so it can be used for orders and purchases again?</>}
          </p>
          <div className="row" style={{ justifyContent: 'flex-end' }}>
            <button className="btn ghost" disabled={confirmBusy} onClick={() => setConfirmAction(null)}>Cancel</button>
            <button className="btn" disabled={confirmBusy} onClick={runConfirmed}>
              {confirmBusy ? 'Please wait...' : confirmAction.mode === 'deactivate' ? 'Yes, deactivate' : 'Yes, activate'}
            </button>
          </div>
        </Modal>
      )}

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
                        <td>{purchase.source === 'PDF_IMPORT' ? 'Imported bill' : purchase.source === 'EXCEL_IMPORT' ? 'Excel import' : 'Manual'}</td>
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
            if (editingBill) {
              return (
                <EditBill purchase={purchase} suppliers={suppliers} onCancel={() => setEditingBill(false)}
                  onSaved={async () => {
                    await openPurchaseDetail(purchase);
                    if (invoiceSupplier) await loadSupplierInvoices(invoiceSupplier, invoicePage);
                    await loadTotals();
                  }} />
              );
            }
            return (
              <>
                {canDeactivate && canEditBill(purchase) && (
                  <button type="button" className="btn" onClick={() => setEditingBill(true)}>Edit bill</button>
                )}
                <div className="purchase-detail-summary">
                  {needsExpiry(purchase) && <div className="alert warn">Some medicines have no expiry, because it was not on the bill. Check the medicine pack, press Edit bill and add it. It can also be added in Generate Medical Bills, when the medicine is first sold.</div>}
                  <p><b>Supplier:</b> {purchase.supplierName} · GSTIN {purchase.supplierGstin || 'Not set'} · Licence {purchase.supplierDrugLicenceNo || 'Not set'} · Email {purchase.supplierEmail || 'Not set'}</p>
                  <p><b>Invoice date:</b> {date(purchase.invoiceDate)} · <b>Received:</b> {date(purchase.receivedDate)} · <b>Due:</b> {date(purchase.dueDate) || 'Not set'}</p>
                  <p><b>Status:</b> {purchase.status || 'ACTIVE'} · <b>Payment:</b> {purchase.paymentStatus || 'UNPAID'} · <b>Source:</b> {purchase.source === 'PDF_IMPORT' ? 'Imported bill' : purchase.source === 'EXCEL_IMPORT' ? 'Excel import' : 'Manual'}</p>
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
                        <td>{item.medicineName}</td><td>{item.batchNo}</td><td>{date(item.mfgDate) || '—'}</td><td>{item.expiryDate ? date(item.expiryDate) : <MissingExpiry />}</td>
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

import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import api, { errMsg } from '../api';
import { useAuth } from '../auth';
import { money } from '../fmt';
import { Empty, Field } from '../components/ui';

const blankItem = () => ({
  medicineName: '',
  strength: '',
  quantity: 1,
  unit: 'strips',
  priority: 'NORMAL',
  note: '',
});
const units = ['strips', 'boxes', 'bottles', 'vials', 'tubes', 'pieces'];
const defaultMessage = 'Hello, please supply the medicines in the attached order sheet. Thank you.';

export default function MedicineOrders() {
  const { hasRole } = useAuth();
  const navigate = useNavigate();
  const canEdit = hasRole('ADMIN', 'MANAGER', 'STOREKEEPER');
  const canSend = hasRole('ADMIN', 'MANAGER', 'STOREKEEPER');
  const canView = hasRole('ADMIN', 'MANAGER', 'STOREKEEPER', 'AUDITOR');
  const [items, setItems] = useState([]);
  const [suppliers, setSuppliers] = useState([]);
  const [purchaseOrderMedicines, setPurchaseOrderMedicines] = useState([]);
  const [form, setForm] = useState(blankItem);
  const [editingId, setEditingId] = useState(null);
  const [search, setSearch] = useState('');
  const [supplierId, setSupplierId] = useState('');
  const [message, setMessage] = useState(defaultMessage);
  const [loading, setLoading] = useState(true);
  const [saving, setSaving] = useState(false);
  const [emailSending, setEmailSending] = useState(false);
  const [sendFormat, setSendFormat] = useState('BOTH');
  const [busyItem, setBusyItem] = useState('');
  const [error, setError] = useState('');
  const [supplierError, setSupplierError] = useState('');
  const [medicineOptionsError, setMedicineOptionsError] = useState('');
  const [toast, setToast] = useState('');
  const [toastBad, setToastBad] = useState(false);
  const toastTimer = useRef(null);

  const loadOrders = useCallback(async () => {
    setError('');
    try {
      const { data } = await api.get('/medicine-orders');
      setItems(data);
    } catch (e) {
      setError(errMsg(e));
    } finally {
      setLoading(false);
    }
  }, []);

  const loadSuppliers = useCallback(async () => {
    try {
      const { data } = await api.get('/suppliers', { params: { active: true } });
      setSuppliers(data);
      setSupplierError('');
      setSupplierId((current) => data.some((supplier) => supplier.id === current)
        ? current : data[0]?.id || '');
    } catch (e) {
      setSupplierError(errMsg(e));
    }
  }, []);

  const loadPurchaseOrderMedicines = useCallback(async () => {
    try {
      const pageSize = 100;
      const { data: firstPage } = await api.get('/supplier-orders', {
        params: { page: 0, pageSize },
      });
      const pageCount = Math.ceil(firstPage.total / firstPage.pageSize);
      const remainingPages = await Promise.all(
        Array.from({ length: Math.max(0, pageCount - 1) }, (_, index) =>
          api.get('/supplier-orders', {
            params: { page: index + 1, pageSize: firstPage.pageSize },
          })),
      );
      const reports = [firstPage, ...remainingPages.map(({ data }) => data)];
      const medicinesByName = new Map();
      reports.flatMap((report) => report.items).forEach((item) => {
        const medicineName = item.medicineName?.trim();
        if (!medicineName) return;
        const key = medicineName.toLocaleLowerCase();
        const current = medicinesByName.get(key);
        if (!current || (item.invoiceDate || '') > (current.invoiceDate || '')) {
          medicinesByName.set(key, {
            medicineName,
            mrp: item.mrp,
            quantityUnit: item.quantityUnit,
            invoiceDate: item.invoiceDate,
          });
        }
      });
      setPurchaseOrderMedicines(
        [...medicinesByName.values()].sort((first, second) =>
          first.medicineName.localeCompare(second.medicineName)),
      );
      setMedicineOptionsError('');
    } catch (e) {
      setMedicineOptionsError(errMsg(e));
    }
  }, []);

  useEffect(() => {
    loadOrders();
    if (canSend) loadSuppliers();
    if (canView) loadPurchaseOrderMedicines();
  }, [canSend, canView, loadOrders, loadPurchaseOrderMedicines, loadSuppliers]);

  useEffect(() => () => window.clearTimeout(toastTimer.current), []);

  const notify = (text, bad = false) => {
    window.clearTimeout(toastTimer.current);
    setToast(text);
    setToastBad(bad);
    toastTimer.current = window.setTimeout(() => setToast(''), 3200);
  };

  const filteredItems = useMemo(() => {
    const query = search.trim().toLowerCase();
    return items.filter((item) => !query || item.medicineName?.toLowerCase().includes(query));
  }, [items, search]);
  const pendingCount = items.filter((item) => !item.reviewed).length;
  const urgentCount = items.filter((item) => item.priority === 'URGENT').length;
  const selectedSupplier = suppliers.find((supplier) => supplier.id === supplierId);
  const purchaseOrderMedicineByName = useMemo(() => new Map(
    purchaseOrderMedicines
      .filter((medicine) => medicine?.medicineName)
      .map((medicine) => [medicine.medicineName.trim().toLocaleLowerCase(), medicine]),
  ), [purchaseOrderMedicines]);
  const selectedPurchaseOrderMedicine = purchaseOrderMedicineByName.get(
    form.medicineName.trim().toLocaleLowerCase(),
  );

  const resetForm = () => {
    setForm(blankItem());
    setEditingId(null);
  };

  const saveItem = async (event) => {
    event.preventDefault();
    setSaving(true);
    setError('');
    const request = {
      medicineName: form.medicineName.trim(),
      strength: form.strength.trim() || null,
      quantity: Number(form.quantity),
      unit: form.unit,
      priority: form.priority,
      note: form.note.trim() || null,
    };
    try {
      if (editingId) {
        await api.put(`/medicine-orders/${editingId}`, request);
        notify('Order item updated.');
      } else {
        await api.post('/medicine-orders', request);
        notify('Item added to the order.');
      }
      resetForm();
      await loadOrders();
    } catch (e) {
      setError(errMsg(e));
    } finally {
      setSaving(false);
    }
  };

  const editItem = (item) => {
    setEditingId(item.id);
    setForm({
      medicineName: item.medicineName,
      strength: item.strength || '',
      quantity: item.quantity,
      unit: item.unit,
      priority: item.priority,
      note: item.note || '',
    });
    window.scrollTo({ top: 0, behavior: 'smooth' });
  };

  const removeItem = async (item) => {
    if (!window.confirm(`Remove ${item.medicineName} from this order?`)) return;
    setBusyItem(item.id);
    try {
      await api.delete(`/medicine-orders/${item.id}`);
      setItems((current) => current.filter((entry) => entry.id !== item.id));
      notify('Item removed from the order.');
    } catch (e) {
      setError(errMsg(e));
    } finally {
      setBusyItem('');
    }
  };

  const setReviewed = async (item) => {
    setBusyItem(item.id);
    try {
      const { data } = await api.patch(`/medicine-orders/${item.id}/reviewed`, { reviewed: !item.reviewed });
      setItems((current) => current.map((entry) => entry.id === item.id ? data : entry));
    } catch (e) {
      setError(errMsg(e));
    } finally {
      setBusyItem('');
    }
  };

  const downloadPdf = async () => {
    setError('');
    try {
      const { data } = await api.get('/medicine-orders/export.pdf', { params: { supplierId: supplierId || undefined }, responseType: 'blob' });
      const url = URL.createObjectURL(data);
      const link = document.createElement('a');
      link.href = url;
      link.download = 'purchase-order.pdf';
      document.body.appendChild(link);
      link.click();
      link.remove();
      window.setTimeout(() => URL.revokeObjectURL(url), 1000);
      notify('Purchase order PDF downloaded.');
    } catch (e) {
      setError(errMsg(e));
    }
  };

  const downloadExcel = async () => {
    setError('');
    try {
      const { data } = await api.get('/medicine-orders/export', { responseType: 'blob' });
      const url = URL.createObjectURL(data);
      const link = document.createElement('a');
      link.href = url;
      link.download = 'medicine-order.xlsx';
      document.body.appendChild(link);
      link.click();
      link.remove();
      window.setTimeout(() => URL.revokeObjectURL(url), 1000);
      notify('Medicine order downloaded.');
    } catch (e) {
      setError(errMsg(e));
    }
  };

  const emailOrder = async (event) => {
    event.preventDefault();
    if (!selectedSupplier?.email) {
      setError('Select a supplier with an email address. You can update supplier contact details on the Suppliers page.');
      return;
    }
    setEmailSending(true);
    setError('');
    try {
      await api.post('/medicine-orders/send', { supplierId, message, format: sendFormat });
      notify(`Order emailed to ${selectedSupplier.email}.`);
    } catch (e) {
      setError(errMsg(e));
    } finally {
      setEmailSending(false);
    }
  };

  if (!canView) return null;

  return (
    <div className="medicine-order-page">
      <header className="medicine-order-top">
        <div>
          <h1>Supplier medicine requests</h1>
          <p className="sub">Add what is running low, review each line, then send it to your supplier.</p>
        </div>
        <div className="medicine-order-tally" aria-live="polite">
          <b>{items.length}</b> items ·{' '}
          <b className={pendingCount ? 'order-tally-warn' : 'order-tally-ok'}>{pendingCount}</b> to review ·{' '}
          <b className={urgentCount ? 'order-tally-bad' : ''}>{urgentCount}</b> urgent
        </div>
      </header>

      {error && <div className="alert err" role="alert">{error}</div>}
      {supplierError && canSend && (
        <div className="alert err" role="alert">{supplierError}</div>
      )}
      {medicineOptionsError && canView && (
        <div className="alert err" role="alert">
          Could not load medicine suggestions from Supplier orders: {medicineOptionsError}
        </div>
      )}

      {canEdit && (
        <section className="panel medicine-order-section">
          <h2>{editingId ? 'Edit item' : 'Add item'}</h2>
          <form className="medicine-order-grid" onSubmit={saveItem}>
            <Field label="Medicine name" full>
              <input required maxLength={150} value={form.medicineName}
                placeholder="e.g. Paracetamol"
                list="purchase-order-medicine-options"
                onChange={(event) => setForm((current) => ({ ...current, medicineName: event.target.value }))} />
              <datalist id="purchase-order-medicine-options">
                {purchaseOrderMedicines.map((medicine) => (
                  <option key={medicine.medicineName} value={medicine.medicineName} />
                ))}
              </datalist>
              <small className="medicine-order-hint">
                Suggestions come from Supplier orders. You can also enter a new medicine.
              </small>
            </Field>
            <Field label="Strength / pack">
              <input maxLength={120} value={form.strength} placeholder="500 mg"
                onChange={(event) => setForm((current) => ({ ...current, strength: event.target.value }))} />
            </Field>
            <Field label="Latest purchase MRP">
              <input readOnly value={selectedPurchaseOrderMedicine
                ? `${money(selectedPurchaseOrderMedicine.mrp)} / ${selectedPurchaseOrderMedicine.quantityUnit === 'PACK' ? 'pack' : 'unit'}`
                : 'Not found in Supplier orders'} />
            </Field>
            <Field label="Quantity">
              <input type="number" min="1" max="100000" required value={form.quantity}
                onChange={(event) => setForm((current) => ({ ...current, quantity: event.target.value }))} />
            </Field>
            <Field label="Unit">
              <select value={form.unit} onChange={(event) => setForm((current) => ({ ...current, unit: event.target.value }))}>
                {units.map((unit) => <option key={unit} value={unit}>{unit}</option>)}
              </select>
            </Field>
            <Field label="Priority">
              <select value={form.priority} onChange={(event) => setForm((current) => ({ ...current, priority: event.target.value }))}>
                <option value="NORMAL">Normal</option>
                <option value="URGENT">Urgent</option>
              </select>
            </Field>
            <Field label="Note for supplier" full>
              <input maxLength={500} value={form.note} placeholder="Brand, batch, expiry preference…"
                onChange={(event) => setForm((current) => ({ ...current, note: event.target.value }))} />
            </Field>
            <div className="medicine-order-actions">
              <button className="btn" disabled={saving}>{saving ? 'Saving...' : editingId ? 'Save changes' : 'Add to order'}</button>
              {editingId && <button type="button" className="btn ghost" onClick={resetForm}>Cancel</button>}
            </div>
          </form>
        </section>
      )}

      <section className="panel medicine-order-section">
        <div className="medicine-order-listhead">
          <h2>Order list</h2>
          <div className="medicine-order-list-tools">
            <button type="button" className="btn ghost" disabled={!items.length} onClick={downloadPdf}>Download PDF</button>
            <button type="button" className="btn ghost" disabled={!items.length} onClick={downloadExcel}>Download Excel</button>
            <input className="medicine-order-search" value={search} onChange={(event) => setSearch(event.target.value)}
              placeholder="Search medicine" aria-label="Search order medicines" />
          </div>
        </div>
        {loading ? <div className="empty">Loading order items...</div> : (
          <div className="scroll">
            <table className="tbl medicine-order-table">
              <thead><tr>
                <th>Reviewed</th><th>Medicine</th><th>Latest MRP</th><th>Strength</th><th>Quantity</th><th>Priority</th><th>Note</th><th />
              </tr></thead>
              <tbody>
                {filteredItems.map((item) => {
                  const medicine = purchaseOrderMedicineByName.get(
                    item.medicineName?.trim().toLocaleLowerCase(),
                  );
                  return (
                    <tr key={item.id} className={item.reviewed ? 'order-reviewed' : ''}>
                      <td>
                        <input type="checkbox" checked={item.reviewed} disabled={!canEdit || busyItem === item.id}
                          onChange={() => setReviewed(item)} aria-label={`Mark ${item.medicineName} reviewed`} />
                      </td>
                      <td className="order-medicine-name">{item.medicineName}</td>
                      <td>{medicine
                        ? `${money(medicine.mrp)} / ${medicine.quantityUnit === 'PACK' ? 'pack' : 'unit'}`
                        : 'No purchase record'}</td>
                      <td>{item.strength || '—'}</td>
                      <td>{item.quantity} {item.unit}</td>
                      <td><span className={`order-tag ${item.priority === 'URGENT' ? 'urgent' : ''}`}>
                        {item.priority === 'URGENT' ? 'Urgent' : 'Normal'}
                      </span></td>
                      <td className="order-note">{item.note || '—'}</td>
                      <td className="order-actions">
                        {canEdit && <>
                          <button className="link" disabled={busyItem === item.id} onClick={() => editItem(item)}>Edit</button>
                          <button className="link danger" disabled={busyItem === item.id} onClick={() => removeItem(item)}>Remove</button>
                        </>}
                      </td>
                    </tr>
                  );
                })}
                {!filteredItems.length && <tr><td colSpan="8"><Empty>
                  {search ? 'No medicines match this search.' : 'No medicines yet. Add the first one above.'}
                </Empty></td></tr>}
              </tbody>
            </table>
          </div>
        )}
      </section>

      {canSend && (
        <section className="panel medicine-order-section">
          <h2>Send to supplier</h2>
          <p className="medicine-order-hint">
            Supplier email is the recipient. Sending also needs an outgoing SMTP server configured for this pharmacy.
          </p>
          {pendingCount > 0 && <p className="medicine-order-hint">{pendingCount} item(s) are not reviewed yet. You can still send.</p>}
          <form className="medicine-order-grid" onSubmit={emailOrder}>
            <Field label="Supplier" full>
              <select required value={supplierId} onChange={(event) => setSupplierId(event.target.value)}>
                <option value="">Select a supplier</option>
                {suppliers.map((supplier) => (
                  <option key={supplier.id} value={supplier.id}>
                    {supplier.name}{supplier.email ? ` · ${supplier.email}` : ' · no email on file'}
                  </option>
                ))}
              </select>
            </Field>
            {selectedSupplier && !selectedSupplier.email && (
              <div className="alert warn medicine-order-full">
                This supplier has no email address. Add it on the <button type="button" className="link"
                  onClick={() => navigate('/suppliers')}>Suppliers page</button>.
              </div>
            )}
            <Field label="Send as">
              <select value={sendFormat} onChange={(event) => setSendFormat(event.target.value)}>
                <option value="BOTH">PDF and Excel</option>
                <option value="PDF">PDF only</option>
                <option value="EXCEL">Excel only</option>
              </select>
            </Field>
            <Field label="Message" full>
              <textarea rows="3" maxLength={1000} value={message}
                onChange={(event) => setMessage(event.target.value)} />
            </Field>
            <div className="medicine-order-actions">
              <button className="btn" disabled={!items.length || !selectedSupplier?.email || emailSending}>
                {emailSending ? 'Sending order...' : 'Send order to supplier'}
              </button>
            </div>
          </form>
          {!suppliers.length && !supplierError && (
            <p className="medicine-order-hint">Add a supplier with an email address before emailing. <button type="button"
              className="link" onClick={() => navigate('/suppliers')}>Manage suppliers</button></p>
          )}
        </section>
      )}

      {toast && <div className={`medicine-order-toast ${toastBad ? 'bad' : ''}`} role={toastBad ? 'alert' : 'status'}>{toast}</div>}
    </div>
  );
}

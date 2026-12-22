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
const DEFAULT_WHATSAPP = '7795339335';
/** wa.me needs country code + digits; Indian 10-digit numbers get 91. */
const waDigits = (phone) => {
  const d = String(phone || '').replace(/\D/g, '').replace(/^0+/, '');
  return d.length === 10 ? `91${d}` : d;
};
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
  const [waNumber, setWaNumber] = useState(DEFAULT_WHATSAPP);
  const [waSending, setWaSending] = useState(false);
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

  const sendWhatsApp = async () => {
    setError('');
    const number = waDigits(waNumber);
    if (number.length < 11) { setError('Enter a valid WhatsApp number (10 digits).'); return; }
    if (!items.length) { setError('Add at least one item before sending an order.'); return; }
    setWaSending(true);
    try {
      const { data } = await api.get('/medicine-orders/export.pdf', { params: { supplierId: supplierId || undefined }, responseType: 'blob' });
      const fileName = `purchase-order-${new Date().toISOString().slice(0, 10)}.pdf`;
      const text = [
        message?.trim() || defaultMessage,
        '',
        selectedSupplier ? `Supplier: ${selectedSupplier.name}` : null,
        ...items.map((item, i) => `${i + 1}. ${item.medicineName}${item.strength ? ` (${item.strength})` : ''} - ${item.quantity} ${item.unit}${item.priority === 'URGENT' ? ' (URGENT)' : ''}`),
      ].filter((line) => line !== null).join('\n');
      const file = new File([data], fileName, { type: 'application/pdf' });
      const isPhone = window.matchMedia?.('(pointer: coarse)').matches;
      if (isPhone && navigator.canShare?.({ files: [file] })) {
        // phones: share sheet → choose WhatsApp → the PDF goes as an attachment
        await navigator.share({ files: [file], text });
        notify('Order shared.');
        return;
      }
      // computer: download the PDF and open the WhatsApp chat with the order text
      const url = URL.createObjectURL(data);
      const link = document.createElement('a');
      link.href = url;
      link.download = fileName;
      document.body.appendChild(link);
      link.click();
      link.remove();
      window.setTimeout(() => URL.revokeObjectURL(url), 1000);
      window.open(`https://wa.me/${number}?text=${encodeURIComponent(text)}`, '_blank', 'noopener');
      notify('WhatsApp opened and PDF downloaded — attach the PDF in the chat.');
    } catch (e) {
      if (e?.name !== 'AbortError') setError(errMsg(e));
    } finally {
      setWaSending(false);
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
          <h1>Supplier Order</h1>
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
          Could not load medicine suggestions from Purchase orders: {medicineOptionsError}
        </div>
      )}

      {canEdit && (
        <section className="panel medicine-order-section">
          <h2>{editingId ? 'Edit item' : 'Add Medicines'}</h2>
          <form className="medicine-order-grid" onSubmit={saveItem}>
            <Field label="Medicine name" full>
              <MedicineCombo value={form.medicineName} options={purchaseOrderMedicines}
                onChange={(medicineName) => setForm((current) => ({ ...current, medicineName }))} />
              <small className="medicine-order-hint">
                {!form.medicineName.trim()
                  ? 'Pick a medicine you bought before, or type a new name.'
                  : selectedPurchaseOrderMedicine
                    ? 'Existing medicine from your purchases.'
                    : 'New medicine — it will be added to this order as typed.'}
              </small>
            </Field>
            <Field label="Strength / pack">
              <input maxLength={120} value={form.strength} placeholder="500 mg"
                onChange={(event) => setForm((current) => ({ ...current, strength: event.target.value }))} />
            </Field>
            <Field label="Latest purchase MRP">
              <input readOnly value={selectedPurchaseOrderMedicine
                ? `${money(selectedPurchaseOrderMedicine.mrp)} / ${selectedPurchaseOrderMedicine.quantityUnit === 'PACK' ? 'pack' : 'unit'}`
                : 'Not found in Purchase orders'} />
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
            Send by email (needs the pharmacy's email set up in Settings) or by WhatsApp.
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
            <Field label="WhatsApp number">
              <div className="mo-wa-number">
                <span className="nrb-prefix">+91</span>
                <input type="tel" inputMode="numeric" maxLength={14} value={waNumber} placeholder="10-digit WhatsApp number"
                  onChange={(event) => setWaNumber(event.target.value.replace(/[^\d]/g, '').slice(-10))} />
              </div>
              {selectedSupplier?.phone && waDigits(selectedSupplier.phone) !== waDigits(waNumber) && (
                <button type="button" className="link mo-wa-use" onClick={() => setWaNumber(String(selectedSupplier.phone).replace(/\D/g, '').slice(-10))}>
                  Use supplier's number (xxxxxx{String(selectedSupplier.phone).replace(/\D/g, '').slice(-4)})
                </button>
              )}
            </Field>
            <div className="medicine-order-actions">
              <button className="btn" disabled={!items.length || !selectedSupplier?.email || emailSending}>
                {emailSending ? 'Sending order...' : 'Send order by email'}
              </button>
              <button type="button" className="btn mo-wa-btn" disabled={!items.length || waSending} onClick={sendWhatsApp}>
                <svg viewBox="0 0 24 24" width="18" height="18" aria-hidden="true"><path fill="currentColor" d="M12.04 2C6.58 2 2.13 6.45 2.13 11.91c0 1.75.46 3.45 1.32 4.95L2.05 22l5.25-1.38a9.9 9.9 0 0 0 4.74 1.21h.01c5.46 0 9.9-4.45 9.9-9.91A9.86 9.86 0 0 0 12.04 2Zm5.8 14.03c-.25.69-1.45 1.32-2 1.36-.51.05-.99.24-3.33-.69-2.82-1.11-4.6-3.99-4.74-4.18-.14-.18-1.13-1.5-1.13-2.87 0-1.36.72-2.03.97-2.31.25-.28.55-.35.74-.35l.53.01c.17.01.4-.06.62.48.24.56.8 1.94.87 2.08.07.14.12.3.02.49-.09.18-.14.3-.28.46-.14.16-.29.36-.42.48-.14.14-.28.29-.12.57.16.28.72 1.19 1.55 1.93 1.07.95 1.96 1.25 2.24 1.39.28.14.44.12.6-.07.17-.19.7-.81.88-1.09.19-.28.37-.23.62-.14.26.09 1.62.76 1.9.9.28.14.46.21.53.33.07.11.07.66-.18 1.35Z"/></svg>
                {waSending ? 'Preparing...' : 'Send on WhatsApp'}
              </button>
            </div>
            <p className="medicine-order-hint medicine-order-full">
              WhatsApp opens with the order list typed in, and the PDF is downloaded — drag it into the chat to attach.
              It is sent from the WhatsApp account logged in on this computer.
            </p>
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

/** Medicine name box: pick one you bought before, or type a new one. */
function MedicineCombo({ value, options, onChange }) {
  const [open, setOpen] = useState(false);
  const [active, setActive] = useState(0);
  const box = useRef(null);
  const listRef = useRef(null);
  const term = value.trim().toLocaleLowerCase();
  const matches = useMemo(() => {
    const list = options.filter((o) => o?.medicineName);
    if (!term) return list.slice(0, 50);
    const starts = list.filter((o) => o.medicineName.toLocaleLowerCase().startsWith(term));
    const contains = list.filter((o) => !o.medicineName.toLocaleLowerCase().startsWith(term)
      && o.medicineName.toLocaleLowerCase().includes(term));
    return [...starts, ...contains].slice(0, 50);
  }, [options, term]);
  const exact = matches.some((o) => o.medicineName.toLocaleLowerCase() === term);
  const showNew = Boolean(term) && !exact;
  const total = matches.length + (showNew ? 1 : 0);

  useEffect(() => {
    if (!open) return undefined;
    const close = (e) => { if (box.current && !box.current.contains(e.target)) setOpen(false); };
    document.addEventListener('mousedown', close);
    return () => document.removeEventListener('mousedown', close);
  }, [open]);
  useEffect(() => { setActive(0); }, [term]);
  useEffect(() => {
    const el = listRef.current?.querySelector(`[data-i="${active}"]`);
    if (el) el.scrollIntoView({ block: 'nearest' });
  }, [active]);

  const choose = (name) => { onChange(name); setOpen(false); };
  const onKey = (e) => {
    if (e.key === 'ArrowDown') { e.preventDefault(); setOpen(true); setActive((i) => Math.min(total - 1, i + 1)); }
    else if (e.key === 'ArrowUp') { e.preventDefault(); setActive((i) => Math.max(0, i - 1)); }
    else if (e.key === 'Enter' && open && total > 0) {
      e.preventDefault();
      if (active < matches.length) choose(matches[active].medicineName); else choose(value.trim());
    } else if (e.key === 'Escape') setOpen(false);
  };
  const mark = (name) => {
    const i = name.toLocaleLowerCase().indexOf(term);
    if (!term || i < 0) return name;
    return <>{name.slice(0, i)}<b>{name.slice(i, i + term.length)}</b>{name.slice(i + term.length)}</>;
  };

  return (
    <div className="mo-combo" ref={box}>
      <input required maxLength={150} value={value} placeholder="Type or pick a medicine, e.g. Paracetamol"
        role="combobox" aria-expanded={open} aria-autocomplete="list" autoComplete="off"
        onFocus={() => setOpen(true)} onClick={() => setOpen(true)} onKeyDown={onKey}
        onChange={(e) => { onChange(e.target.value); setOpen(true); }} />
      <button type="button" className="mo-combo-toggle" tabIndex={-1} aria-label="Show medicines"
        onClick={() => setOpen((o) => !o)}>▾</button>
      {open && total > 0 && (
        <ul className="mo-combo-list" role="listbox" ref={listRef}>
          {matches.length > 0 && <li className="mo-combo-group">From your purchases</li>}
          {matches.map((o, i) => (
            <li key={o.medicineName} data-i={i} role="option" aria-selected={active === i}
              className={`mo-combo-item${active === i ? ' on' : ''}`}
              onMouseEnter={() => setActive(i)} onMouseDown={(e) => { e.preventDefault(); choose(o.medicineName); }}>
              <span className="mo-combo-name">{mark(o.medicineName)}</span>
              {o.mrp != null && <span className="mo-combo-meta">{money(o.mrp)} / {o.quantityUnit === 'PACK' ? 'pack' : 'unit'}</span>}
            </li>
          ))}
          {showNew && (
            <li data-i={matches.length} role="option" aria-selected={active === matches.length}
              className={`mo-combo-item mo-combo-new${active === matches.length ? ' on' : ''}`}
              onMouseEnter={() => setActive(matches.length)} onMouseDown={(e) => { e.preventDefault(); choose(value.trim()); }}>
              <span>+ Add new medicine: <b>"{value.trim()}"</b></span>
            </li>
          )}
        </ul>
      )}
    </div>
  );
}

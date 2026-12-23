import { useState } from 'react';
import api, { errMsg } from '../api';
import { money } from '../fmt';
import { InvoiceColumnHeads, invoiceColumns } from './invoiceColumns';
import { Field } from './ui';

export const canEditBill = (purchase) => (purchase.status || 'ACTIVE') === 'ACTIVE' && purchase.stockReceived !== false;

/** Some rows were saved without an expiry, because the bill did not show it. */
export const needsExpiry = (purchase) => canEditBill(purchase) && (purchase.items || []).some((item) => !item.expiryDate);

/** Corrects a saved bill. The server moves its payments and stock along with it. */
export default function EditBill({ purchase, suppliers, onCancel, onSaved }) {
  // older manual bills were calculated with a discount, so their quantities and amounts stay as they are
  const amounts = ['PDF_IMPORT', 'MANUAL'].includes(purchase.source) && purchase.discountAmount == null;
  const [head, setHead] = useState({
    supplierId: purchase.supplierId, invoiceNo: purchase.supplierInvoiceNo, invoiceDate: purchase.invoiceDate, total: purchase.total,
  });
  const [lines, setLines] = useState(() => (purchase.items || []).map((item) => ({
    name: item.medicineName || item.supplierItemName, batchNo: item.batchNo || '', expiryDate: item.expiryDate || '', noExpiry: !item.expiryDate, mrp: item.mrp ?? '',
    rate: item.rate ?? '', qty: item.packs || item.qty || 0, freeQty: item.freePacks || item.freeQty || 0, totalAmount: item.lineTotal ?? '',
    pack: item.pack || '', hsnCode: item.hsnCode || '', gstPercent: item.gstPercent ?? '',
  })));
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState('');
  const setLine = (index, field, value) => setLines(lines.map((line, i) => (i === index ? { ...line, [field]: value } : line)));
  const number = (value) => (value === '' || value == null ? null : Number(value));
  const sum = lines.reduce((total, line) => total + Number(line.totalAmount || 0), 0);

  const save = async (event) => {
    event.preventDefault();
    setSaving(true);
    setError('');
    try {
      await api.put(`/purchases/${purchase.id}`, {
        ...head,
        total: number(head.total),
        lines: lines.map(({ name, noExpiry, pack, hsnCode, gstPercent, ...line }) => ({
          ...line, expiryDate: line.expiryDate || null, mrp: number(line.mrp), rate: number(line.rate),
          qty: number(line.qty), freeQty: number(line.freeQty), totalAmount: number(line.totalAmount),
        })),
      });
    } catch (e) {
      setError(errMsg(e));
      setSaving(false);
      return;
    }
    onSaved();
  };

  const amount = { min: '0', step: '0.01', disabled: !amounts };
  const count = { min: '0', step: '1', disabled: !amounts };
  // shown for checking only; the name is changed on the Medicines page
  const fixed = { required: false, disabled: true };
  const inputs = {
    qty: count, freeQty: count, pack: fixed, hsnCode: fixed, gstPercent: fixed,
    mrp: { min: '0.01', step: '0.01' }, rate: { ...amount, step: 'any' }, totalAmount: amount,
  };

  return (
    <form onSubmit={save} className="edit-bill">
      <div className="form">
        <Field label="Supplier"><select required value={head.supplierId} onChange={(e) => setHead({ ...head, supplierId: e.target.value })}>
          {!suppliers.some((supplier) => supplier.id === purchase.supplierId) && <option value={purchase.supplierId}>{purchase.supplierName}</option>}
          {suppliers.filter((supplier) => supplier.active !== false || supplier.id === purchase.supplierId)
            .map((supplier) => <option key={supplier.id} value={supplier.id}>{supplier.name}</option>)}
        </select></Field>
        <Field label="Invoice no."><input required maxLength={50} value={head.invoiceNo} onChange={(e) => setHead({ ...head, invoiceNo: e.target.value })} /></Field>
        <Field label="Invoice date"><input type="date" required value={head.invoiceDate} onChange={(e) => setHead({ ...head, invoiceDate: e.target.value })} /></Field>
        <Field label="Grand Total"><input type="number" min="0.01" step="0.01" required disabled={!amounts} value={head.total} onChange={(e) => setHead({ ...head, total: e.target.value })} /></Field>
      </div>
      <div className="pdf-import-table-scroll">
        <table className="tbl pdf-import-table">
          <InvoiceColumnHeads />
          <tbody>{lines.map((line, index) => (
            <tr key={index}>{invoiceColumns.map(({ field, label, type, className }) => (
              <td key={field} data-label={label} className={className || ''}>
                {field === 'itemName' ? <b className="edit-name">{line.name}</b> : (
                  <input aria-label={`${label}, row ${index + 1}`} type={type} required={field !== 'expiryDate' || !line.noExpiry}
                    className={field === 'expiryDate' && !line.expiryDate ? 'pdf-ocr-missing' : ''} value={line[field]} {...inputs[field]}
                    onChange={(e) => setLine(index, field, e.target.value)} />
                )}
              </td>
            ))}</tr>
          ))}</tbody>
        </table>
      </div>
      <p className="import-help">
        {amounts ? `All rows add up to ${money(sum)}. Stock changes when you change Qty or Free.`
          : 'The quantity and amounts of this older bill cannot be changed here.'} Grey boxes cannot be changed here. To change a medicine name, use the Medicines page.
      </p>
      {lines.some((line) => !line.expiryDate) && <div className="alert warn">Add the expiry from the medicine pack in the marked rows. Medicines without an expiry cannot be sold.</div>}
      {error && <div className="alert err" role="alert">{error}</div>}
      <div className="edit-bill-actions">
        <button className="btn" disabled={saving}>{saving ? 'Saving…' : 'Save changes'}</button>
        <button type="button" className="btn ghost" disabled={saving} onClick={onCancel}>Cancel</button>
      </div>
    </form>
  );
}

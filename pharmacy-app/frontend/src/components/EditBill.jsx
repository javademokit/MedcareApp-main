import { useState } from 'react';
import api, { errMsg } from '../api';
import { money } from '../fmt';
import { Field } from './ui';

export const canEditBill = (purchase) => (purchase.status || 'ACTIVE') === 'ACTIVE' && purchase.stockReceived !== false;

/** Some rows were saved without an expiry, because the bill did not show it. */
export const needsExpiry = (purchase) => canEditBill(purchase) && (purchase.items || []).some((item) => !item.expiryDate);

/** Corrects a saved bill. The server moves its payments and stock along with it. */
export default function EditBill({ purchase, suppliers, onCancel, onSaved }) {
  // manually entered bills carry a GST split, so their quantities and amounts stay as they are
  const amounts = purchase.source === 'PDF_IMPORT' && purchase.cgstAmount == null && purchase.igstAmount == null;
  const [head, setHead] = useState({
    supplierId: purchase.supplierId, invoiceNo: purchase.supplierInvoiceNo, invoiceDate: purchase.invoiceDate, total: purchase.total,
  });
  const [lines, setLines] = useState(() => (purchase.items || []).map((item) => ({
    name: item.medicineName || item.supplierItemName, batchNo: item.batchNo || '', expiryDate: item.expiryDate || '', noExpiry: !item.expiryDate, mrp: item.mrp ?? '',
    rate: item.rate ?? '', qty: item.packs || item.qty || 0, freeQty: item.freePacks || item.freeQty || 0, totalAmount: item.lineTotal ?? '',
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
        lines: lines.map(({ name, noExpiry, ...line }) => ({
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

  const cell = (line, index, field, props) => (
    <td><input aria-label={`${props.label}, row ${index + 1}`} required value={line[field]} {...props} label={undefined}
      onChange={(e) => setLine(index, field, e.target.value)} /></td>
  );
  const amount = { type: 'number', min: '0', step: '0.01', disabled: !amounts };
  const count = { type: 'number', min: '0', step: '1', disabled: !amounts };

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
      <div className="scroll">
        <table className="tbl"><thead><tr><th>Medicine</th><th>Qty</th><th>Free</th><th>Batch</th><th>Expiry</th><th>MRP</th><th>S.Rate</th><th>Total Amount</th></tr></thead>
          <tbody>{lines.map((line, index) => (
            <tr key={index}>
              <td>{line.name}</td>
              {cell(line, index, 'qty', { label: 'Qty', className: 'edit-s', ...count })}
              {cell(line, index, 'freeQty', { label: 'Free', className: 'edit-s', ...count })}
              {cell(line, index, 'batchNo', { label: 'Batch', className: 'edit-l' })}
              {cell(line, index, 'expiryDate', { label: 'Expiry', type: 'date', required: !line.noExpiry, className: `edit-l${line.expiryDate ? '' : ' pdf-ocr-missing'}` })}
              {cell(line, index, 'mrp', { label: 'MRP', className: 'edit-m', type: 'number', min: '0.01', step: '0.01' })}
              {cell(line, index, 'rate', { label: 'S.Rate', className: 'edit-m', ...amount, step: 'any' })}
              {cell(line, index, 'totalAmount', { label: 'Total Amount', className: 'edit-m', ...amount })}
            </tr>
          ))}</tbody>
        </table>
      </div>
      <p className="import-help">
        {amounts ? `All rows add up to ${money(sum)}. Stock changes when you change Qty or Free.`
          : 'To change the quantity or amount of this bill, void it and enter it again.'} To change a medicine name, use the Medicines page.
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

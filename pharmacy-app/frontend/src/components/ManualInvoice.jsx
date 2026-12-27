import { useEffect, useRef, useState } from 'react';
import api, { errMsg } from '../api';
import { money } from '../fmt';
import { Field, Modal } from './ui';
import { InvoiceColumnHeads, invoiceColumns } from './invoiceColumns';
import { blankPdfLine, lineLooksOdd, lineStockProblems, localDateString, medicineKey, missingPdfValue, packUnits } from './invoiceLines';

const isBlank = ({ unsure, ...line }) => Object.values(line).every((value) => missingPdfValue(value));
const number = (value) => (missingPdfValue(value) ? null : Number(value));
const round2 = (value) => Math.round((value + Number.EPSILON) * 100) / 100;

/** Types in a supplier invoice by hand: the same details, table and checks as Import Supplier Invoices, without a file.
    With `saved` it starts with the lines of a saved bill ({ id, draft }) and puts them into stock. */
export default function ManualInvoice({ suppliers, meds, stockRequest, saved, onClose, onSaved }) {
  const requested = meds.find((medicine) => medicine.id === stockRequest?.medicineId);
  const [head, setHead] = useState(() => (saved ? {
    supplierId: (suppliers.find((s) => s.id === saved.draft.supplierId) || suppliers.find((s) => medicineKey(s.name) === medicineKey(saved.draft.supplierName)))?.id || '',
    invoiceNo: saved.draft.invoiceNo || '', invoiceDate: saved.draft.invoiceDate || '', grandTotal: saved.draft.grandTotal ?? '',
  } : { supplierId: '', invoiceNo: '', invoiceDate: localDateString(new Date()), grandTotal: '' }));
  // totalAmount and grandTotal stay empty until they are typed; until then the calculated amount is shown and saved
  const [lines, setLines] = useState(() => (saved?.draft.lines.length ? saved.draft.lines.map((line) => ({
    ...blankPdfLine, ...Object.fromEntries(Object.entries(line).filter(([, value]) => value !== null)),
  })) : [
    requested ? {
      ...blankPdfLine, itemName: requested.brandName, pack: String(requested.unitsPerPack ?? ''),
      hsnCode: requested.hsnCode || '', gstPercent: requested.gstPercent ?? '',
      qty: Math.max(1, Math.ceil(Number(stockRequest.requestedUnits || 1) / Math.max(1, Number(requested.unitsPerPack || 1)))),
    } : { ...blankPdfLine },
    { ...blankPdfLine }, { ...blankPdfLine },
  ]));
  const [tried, setTried] = useState(false);
  const [changed, setChanged] = useState(false);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState('');
  const table = useRef(null);
  const addedRow = useRef(false);

  useEffect(() => {
    if (!addedRow.current) return;
    addedRow.current = false;
    table.current?.querySelector('tbody tr:last-child input')?.focus();
  }, [lines.length]);

  const byName = new Map();
  meds.forEach((medicine) => { const key = medicineKey(medicine.brandName); if (!byName.has(key)) byName.set(key, medicine); });
  const known = (line) => byName.get(medicineKey(line.itemName));

  const complete = (line) => {
    const amount = Number(line.qty) * Number(line.rate) * (1 + Number(line.gstPercent || 0) / 100);
    return {
      ...line,
      unitsPerPack: packUnits(line.pack) ?? (missingPdfValue(line.unitsPerPack) ? known(line)?.unitsPerPack ?? '' : line.unitsPerPack),
      totalAmount: !missingPdfValue(line.totalAmount) ? line.totalAmount
        : !missingPdfValue(line.qty) && !missingPdfValue(line.rate) && Number.isFinite(amount) ? round2(amount) : '',
    };
  };
  const rows = lines.map((line, index) => ({ row: index + 1, blank: isBlank(line), line: isBlank(line) ? line : complete(line) }));
  const filled = rows.filter((row) => !row.blank);
  const sum = round2(filled.reduce((total, { line }) => total + (Number(line.totalAmount) || 0), 0));
  // many suppliers print the row amounts without GST
  const sumWithGst = round2(filled.reduce((total, { line }) => total + (Number(line.totalAmount) || 0) * (1 + (Number(line.gstPercent) || 0) / 100), 0));
  const grandTotal = !missingPdfValue(head.grandTotal) ? head.grandTotal : sum > 0 ? Math.round(sum) : '';

  const lineProblems = ({ line }) => {
    const list = lineStockProblems(line, known(line));
    if (!list.includes('Qty') && ![line.qty, line.freeQty].every((value) => missingPdfValue(value) || (Number.isInteger(Number(value)) && Number(value) >= 0))) list.push('Qty and Free (whole numbers)');
    if (missingPdfValue(line.totalAmount) || !(Number(line.totalAmount) >= 0)) list.push('Total Amount');
    return list;
  };
  const headProblems = [
    !head.supplierId && 'Supplier', !head.invoiceNo.trim() && 'Invoice number', !head.invoiceDate && 'Invoice date',
    head.invoiceDate > localDateString(new Date()) && 'Invoice date (it is in the future)',
    !filled.length && 'At least one medicine', filled.length > 0 && !(Number(grandTotal) > 0) && 'Grand Total',
  ].filter(Boolean);
  const rowProblems = filled.map((row) => ({ ...row, list: lineProblems(row) })).filter((row) => row.list.length);
  const noExpiry = filled.filter(({ line }) => line.itemName?.trim() && !line.expiryDate);
  const newMedicines = new Set(filled.filter(({ line }) => line.itemName?.trim() && !known(line)).map(({ line }) => medicineKey(line.itemName))).size;
  const duplicate = /already been entered/i.test(error);

  const setField = (field, value) => { setChanged(true); setHead((current) => ({ ...current, [field]: value })); };
  const setLine = (index, field, value) => {
    setChanged(true);
    setLines((current) => current.map((line, i) => {
      if (i !== index) return line;
      const next = { ...line, [field]: value };
      if (line.unsure) next.unsure = line.unsure.filter((name) => name !== field);
      if (field === 'pack') next.unitsPerPack = '';
      if (field === 'itemName') {
        // a medicine that is already in the catalogue brings its pack, HSN code and GST; another name takes them away again
        const before = known(line);
        const medicine = known(next);
        [['pack', 'unitsPerPack'], ['hsnCode', 'hsnCode'], ['gstPercent', 'gstPercent']].forEach(([target, source]) => {
          if (missingPdfValue(line[target]) || (before && String(line[target]) === String(before[source] ?? ''))) next[target] = String(medicine?.[source] ?? '');
        });
      }
      return next;
    }));
  };
  const addRow = () => { addedRow.current = true; setLines((current) => [...current, { ...blankPdfLine }]); };
  const removeRow = (index) => {
    setChanged(true);
    setLines((current) => (current.length > 1 ? current.filter((_, i) => i !== index) : [{ ...blankPdfLine }]));
  };

  const close = () => {
    if (saving || (changed && !window.confirm('Close and discard this invoice?'))) return;
    onClose();
  };

  const save = async () => {
    setTried(true);
    if (headProblems.length || rowProblems.length) return;
    if (stockRequest && !stockRequest.medicineId) {
      setError('Create this medicine in the catalogue before recording its supplier stock.');
      return;
    }
    if (stockRequest && !filled.some(({ line }) => known(line)?.id === stockRequest.medicineId
      || medicineKey(line.itemName) === medicineKey(stockRequest.medicineName))) {
      setError(`Add ${stockRequest.medicineName} to this invoice to complete the stock request.`);
      return;
    }
    const odd = filled.filter(({ line }) => lineLooksOdd(line)).map(({ row, line }) => `Row ${row}: ${line.itemName}`);
    if (odd.length && !window.confirm(`Qty, S.Rate and Total Amount do not fit together:\n${odd.join('\n')}\n\nHave you checked these rows on the paper bill?`)) return;
    setSaving(true);
    try {
      const { data } = await api.post(saved ? `/bill-text/bills/${saved.id}/stock` : '/purchases/manual', {
        supplierId: head.supplierId,
        invoice: {
          invoiceNo: head.invoiceNo.trim(), invoiceDate: head.invoiceDate, grandTotal: Number(grandTotal),
          ocrWarnings: [], reviewConfirmed: true, aiAssisted: false,
          lines: filled.map(({ line }) => ({
            itemName: line.itemName.trim(), qty: number(line.qty) ?? 0, freeQty: number(line.freeQty) ?? 0,
            pack: String(line.pack).trim() || null, unitsPerPack: number(line.unitsPerPack), batchNo: line.batchNo.trim(),
            hsnCode: String(line.hsnCode).trim() || null, expiryDate: line.expiryDate || null, mrp: number(line.mrp),
            rate: number(line.rate), gstPercent: number(line.gstPercent), totalAmount: number(line.totalAmount),
          })),
        },
      });
      await onSaved(data);
    } catch (problem) {
      setError(errMsg(problem));
      setSaving(false);
    }
  };

  const missing = (line, blank, field) => tried && !blank && !['freeQty', 'hsnCode', 'expiryDate'].includes(field) && missingPdfValue(line[field]);

  return (
    <>
      {error && (
        <div className="import-error-popup">
          <Modal centered title={duplicate ? 'Bill already entered' : 'Please check'} onClose={() => setError('')}>
            <div className="import-error-body" role="alert"
              onKeyDown={(event) => { if (event.key === 'Escape') { event.stopPropagation(); setError(''); } }}>
              <span className="import-error-icon" aria-hidden="true">!</span>
              <p><b>{error}</b></p>
              {duplicate && <p>Bill {head.invoiceNo} from this supplier is already saved. Nothing was added again.</p>}
              <button type="button" className="btn" autoFocus onClick={() => setError('')}>OK</button>
            </div>
          </Modal>
        </div>
      )}
      <Modal title={saved ? 'Add to billing stock' : 'Manual Invoice entry'} wide scrollable hideClose onClose={close}>
        <form onSubmit={(event) => event.preventDefault()} className="stack">
          {stockRequest && <div className="alert">
            Receiving {stockRequest.medicineName} · {stockRequest.requestedUnits} units requested. Correct the Qty if a different number of packs came.
          </div>}
          <div className="form purchase-invoice-fields">
            <Field label="Supplier" full><select value={head.supplierId} onChange={(event) => setField('supplierId', event.target.value)}
              className={tried && !head.supplierId ? 'pdf-ocr-missing' : ''}>
              <option value="">Select a supplier</option>
              {suppliers.map((supplier) => <option key={supplier.id} value={supplier.id}>{supplier.name}{supplier.gstin ? ` · ${supplier.gstin}` : ''}</option>)}
            </select></Field>
            <Field label="Invoice number"><input maxLength={50} value={head.invoiceNo} className={tried && !head.invoiceNo.trim() ? 'pdf-ocr-missing' : ''}
              onChange={(event) => setField('invoiceNo', event.target.value)} /></Field>
            <Field label="Invoice date"><input type="date" max={localDateString(new Date())} value={head.invoiceDate}
              onChange={(event) => setField('invoiceDate', event.target.value)} /></Field>
          </div>
          {saved && <p className="import-help"><b>Check every line with the bill, above all batch, expiry, MRP and pack.</b> These values are used when you sell the medicine. <mark>Yellow</mark> = not read clearly.</p>}
          <p className="import-help">{saved ? '' : 'Copy each line from the bill. '}Pack is as printed, such as 10, 15'S, 100ML or VIAL. If the expiry shows only a month, choose its last day. Amounts are worked out for you; change them if the bill shows something else.</p>
          <div className="pdf-import-table-scroll" ref={table}>
            <table className="tbl pdf-import-table">
              <InvoiceColumnHeads />
              <tbody>
                {rows.map(({ row, blank, line }, index) => (
                  <tr key={index}>
                    {invoiceColumns.map((column) => (
                      <td key={column.field} data-label={column.label} className={column.className || ''}>
                        <input type={column.type} aria-label={`Row ${row} ${column.label}`}
                          list={column.field === 'itemName' ? 'manual-medicine-names' : undefined}
                          min={column.type === 'number' ? 0 : undefined}
                          step={column.type === 'number' ? (['qty', 'freeQty'].includes(column.field) ? 1 : 'any') : undefined}
                          value={line[column.field] ?? ''}
                          className={missing(line, blank, column.field) || (['qty', 'rate', 'totalAmount'].includes(column.field) && lineLooksOdd(line)) ? 'pdf-ocr-missing' : ''}
                          style={line.unsure?.includes(column.field) ? { background: '#ffefb0' } : undefined}
                          onChange={(event) => setLine(index, column.field, event.target.value)} />
                        {saved && column.field === 'pack' && Number(line.unitsPerPack) >= 1 && (Number(line.qty) || 0) + (Number(line.freeQty) || 0) > 0 && (
                          <small className="pdf-stock-note">= {((Number(line.qty) || 0) + (Number(line.freeQty) || 0)) * Number(line.unitsPerPack)} pieces</small>
                        )}
                        {column.field === 'pack' && line.pack && packUnits(line.pack) == null && !known(line) && (
                          <label className="pdf-pack-units">Pieces in 1 pack
                            <input type="number" min="1" step="1" value={lines[index].unitsPerPack} className={Number(line.unitsPerPack) >= 1 ? '' : 'pdf-ocr-missing'}
                              onChange={(event) => setLine(index, 'unitsPerPack', event.target.value)} />
                          </label>
                        )}
                        {column.field === 'itemName' && !blank && (
                          <small className="pdf-stock-note">
                            {line.itemName?.trim() ? `${known(line) ? 'In catalogue' : 'New medicine'} · ` : ''}
                            <button type="button" className="link" aria-label={`Remove row ${row}`} disabled={saving} onClick={() => removeRow(index)}>Remove</button>
                          </small>
                        )}
                      </td>
                    ))}
                  </tr>
                ))}
              </tbody>
              <tfoot>
                <tr className="pdf-grand-total">
                  <td colSpan={invoiceColumns.length - 1}>
                    <label htmlFor="manual-grand-total">Grand Total <small>(check it against the invoice)</small></label>
                  </td>
                  <td>
                    <input id="manual-grand-total" type="number" min="0" step="any" inputMode="decimal" placeholder="0.00" value={grandTotal}
                      className={tried && !(Number(grandTotal) > 0) ? 'pdf-ocr-missing' : ''}
                      onChange={(event) => setField('grandTotal', event.target.value)} />
                  </td>
                </tr>
              </tfoot>
            </table>
          </div>
          <datalist id="manual-medicine-names">{meds.map((medicine) => <option key={medicine.id} value={medicine.brandName} />)}</datalist>
          <div className="row">
            <button type="button" className="btn ghost" disabled={saving} onClick={addRow}>+ Add item</button>
          </div>
          {!missingPdfValue(head.grandTotal) && Math.abs(Number(head.grandTotal) - sum) > 1 && Math.abs(Number(head.grandTotal) - sumWithGst) > 1 && sum > 0 && (
            <div className="alert warn">The rows add up to {money(sum)}, but the Grand Total is {money(Number(head.grandTotal))}. Please check them with the bill.</div>
          )}
          {tried && (headProblems.length > 0 || rowProblems.length > 0) && (
            <div className="alert err" role="alert">
              <b>Fill these before {saved ? 'adding to stock' : 'saving'}:</b>
              <ul className="import-problem-list">
                {headProblems.map((problem) => <li key={problem}>{problem}</li>)}
                {rowProblems.map(({ row, line, list }) => <li key={row}>Row {row} ({line.itemName || 'no name'}): {list.join(', ')}</li>)}
              </ul>
            </div>
          )}
          {noExpiry.length > 0 && (
            <div className="alert warn"><b>No expiry: {noExpiry.map(({ row, line }) => `row ${row} (${line.itemName})`).join(', ')}.</b> You can {saved ? 'add it' : 'save the bill'}, but this medicine cannot be sold until its expiry is added.</div>
          )}
          {newMedicines > 0 && (
            <p className="import-help">{newMedicines} new {newMedicines === 1 ? 'medicine' : 'medicines'} will be added as Available (OTC). For prescription medicines, change the schedule on the Medicines page before selling.</p>
          )}
          <div className="row import-actions">
            <button type="button" className="btn ghost" disabled={saving} onClick={close}>Close</button>
            <button type="button" className="btn" aria-live="polite" disabled={saving} onClick={save}>{saving ? 'Saving...' : saved ? 'Add to stock' : 'Save Invoice'}</button>
          </div>
        </form>
      </Modal>
    </>
  );
}

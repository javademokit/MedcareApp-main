/** The columns of a supplier invoice: the same on the import page, in the opened invoice and in its edit form. */
export const invoiceColumns = [
  { field: 'itemName', label: 'Item Description', type: 'text', className: 'pdf-item-name-cell' },
  { field: 'qty', label: 'Qty', type: 'number', width: 58, className: 'num' },
  { field: 'freeQty', label: 'Free', type: 'number', width: 58, className: 'num', optional: true },
  { field: 'pack', label: 'Pack', type: 'text', width: 82 },
  { field: 'batchNo', label: 'Batch', type: 'text', width: 124 },
  { field: 'hsnCode', label: 'HSN code', type: 'text', width: 98 },
  { field: 'expiryDate', label: 'Expiry', type: 'date', width: 142 },
  { field: 'mrp', label: 'MRP', type: 'number', width: 84, className: 'num' },
  { field: 'rate', label: 'S.Rate', type: 'number', width: 84, className: 'num' },
  { field: 'gstPercent', label: 'GST %', type: 'number', width: 58, className: 'num' },
  { field: 'totalAmount', label: 'Total Amount', type: 'number', width: 110, className: 'num' },
];

export const InvoiceColumnHeads = () => (
  <>
    <colgroup>{invoiceColumns.map((column) => <col key={column.field} style={column.width ? { width: column.width } : undefined} />)}</colgroup>
    <thead><tr>{invoiceColumns.map((column) => (
      <th key={column.field} className={column.className || ''}>{column.label}</th>
    ))}</tr></thead>
  </>
);

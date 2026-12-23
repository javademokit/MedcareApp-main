/** Rules for one line of a supplier invoice, shared by the import window and Manual Invoice entry. */
export const missingPdfValue = (value) => value === null || value === undefined || value === '';
export const blankPdfLine = {
  itemName: '', qty: '', freeQty: '', pack: '', unitsPerPack: '', batchNo: '', expiryDate: '', mrp: '', rate: '', gstPercent: '', hsnCode: '', totalAmount: '',
};
export const medicineKey = (name) => String(name || '').normalize('NFD').replace(/\p{M}/gu, '').toUpperCase().replace(/[^A-Z0-9]/g, '');
/** Tablets or pieces in one pack, from the printed text: 10 and 15'S as printed, 10X20 = strips of 20, 100ML, 25GM and VIAL = 1.
    Null when it is not clear (100'S). Same rules as LocalBillReader.unitsPerPack on the server. */
export const packUnits = (pack) => {
  const text = String(pack ?? '').toUpperCase().replace(/[\s'`*’.]+$/, '').trim();
  if (!text) return null;
  if (/\d\s*(ML|LTR|L|GMS?|G|MG|KG|MCG)\b/.test(text) || /^(1\s*)?(VIAL|AMP|AMPOULE|BOTTLE|BOT|TUBE|PCS?|NOS?|KIT|INJ|UNIT|SACHET|JAR)S?$/.test(text)) return 1;
  const units = Number(text.match(/^(?:\d{1,3}\s*[X*]\s*)?(\d{1,3})(?:\s*['`*’]?\s*(?:S|TABS?|CAPS?|T|C))?$/)?.[1]);
  return units >= 1 && units < 50 ? units : null;
};
/** What stops one line from going into stock (the server checks the same again). */
export const lineStockProblems = (line, known) => {
  const n = (value) => (missingPdfValue(value) ? NaN : Number(value));
  const problems = [];
  if (!line.itemName?.trim()) problems.push('Item Description');
  if (!((n(line.qty) || 0) + (n(line.freeQty) || 0) >= 1)) problems.push('Qty');
  if (!(n(line.unitsPerPack) >= 1)) problems.push('Pieces in 1 pack');
  else if (known && Number(line.unitsPerPack) !== known.unitsPerPack) problems.push(`Pieces in 1 pack (catalogue has ${known.unitsPerPack})`);
  if (!line.batchNo?.trim()) problems.push('Batch');
  // an empty expiry is allowed: some bills do not print it, and it can be added later in the saved bill
  if (line.expiryDate && line.expiryDate <= localDateString(new Date())) problems.push('Expiry (already expired)');
  if (!(n(line.mrp) > 0)) problems.push('MRP');
  if (!(n(line.rate) >= 0)) problems.push('S.Rate');
  if (![0, 5, 12, 18, 28, 40].includes(n(line.gstPercent))) problems.push('GST %');
  return problems;
};
/** Qty x rate far away from the printed total: the quantity, rate or total was probably misread. */
export const lineLooksOdd = (line) => {
  const expected = Number(line.qty) * Number(line.rate);
  const total = Number(line.totalAmount);
  return expected > 0 && total > 0 && (total / expected < 0.5 || total / expected > 1.35);
};
export const localDateString = (value) => `${value.getFullYear()}-${String(value.getMonth() + 1).padStart(2, '0')}-${String(value.getDate()).padStart(2, '0')}`;

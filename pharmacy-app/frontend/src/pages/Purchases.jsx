import { useEffect, useRef, useState } from 'react';
import { useLocation, useNavigate } from 'react-router-dom';
import api, { errMsg } from '../api';
import { useAuth } from '../auth';
import { date, money } from '../fmt';
import { Empty, Field, MissingExpiry, Modal } from '../components/ui';
import EditBill, { canEditBill, needsExpiry } from '../components/EditBill';

const NEW_MED = '__new__';
const blankNewMed = { brandName: '', genericName: '', manufacturer: '', dosageForm: 'Tablet', unitsPerPack: 10, hsnCode: '', gstPercent: 12, schedule: 'OTC' };
const blankItem = { medicineId: '', newMed: blankNewMed, batchNo: '', mfgDate: '', expiryDate: '', packs: 1, freePacks: 0, rate: '', mrp: '', discountPercent: 0 };
const blankPdfLine = {
  itemName: '', qty: '', freeQty: '', unitsPerPack: '', batchNo: '', expiryDate: '', mrp: '', rate: '', gstPercent: '', hsnCode: '', totalAmount: '',
};
const supplierPdfReviewColumns = [
  { field: 'itemName', label: 'Item name', type: 'text', className: 'pdf-item-name-cell' },
  { field: 'qty', label: 'Qty', type: 'number', className: 'num pdf-w-s' },
  { field: 'freeQty', label: 'Free', type: 'number', className: 'num pdf-w-s', optional: true },
  { field: 'unitsPerPack', label: 'Units / pack', type: 'number', className: 'num pdf-w-s' },
  { field: 'batchNo', label: 'Batch', type: 'text', className: 'pdf-w-l' },
  { field: 'expiryDate', label: 'Expiry', type: 'date', className: 'pdf-w-l' },
  { field: 'mrp', label: 'MRP', type: 'number', className: 'num pdf-w-m' },
  { field: 'rate', label: 'S.Rate', type: 'number', className: 'num pdf-w-m' },
  { field: 'gstPercent', label: 'GST %', type: 'number', className: 'num pdf-w-s' },
  { field: 'hsnCode', label: 'HSN code', type: 'text', className: 'pdf-w-m' },
  { field: 'totalAmount', label: 'Total Amount', type: 'number', className: 'num pdf-w-m' },
];
const medicineKey = (name) => String(name || '').normalize('NFD').replace(/\p{M}/gu, '').toUpperCase().replace(/[^A-Z0-9]/g, '');
/** What stops one line from going into stock (the server checks the same again). */
const lineStockProblems = (line, known) => {
  const n = (value) => (missingPdfValue(value) ? NaN : Number(value));
  const problems = [];
  if (!line.itemName?.trim()) problems.push('item name');
  if (!((n(line.qty) || 0) + (n(line.freeQty) || 0) >= 1)) problems.push('Qty');
  if (!(n(line.unitsPerPack) >= 1)) problems.push('Units / pack');
  else if (known && Number(line.unitsPerPack) !== known.unitsPerPack) problems.push(`Units / pack (catalogue has ${known.unitsPerPack})`);
  if (!line.batchNo?.trim()) problems.push('Batch');
  // an empty expiry is allowed: some bills do not print it, and it can be added later in the saved bill
  if (line.expiryDate && line.expiryDate <= localDateString(new Date())) problems.push('Expiry (already expired)');
  if (!(n(line.mrp) > 0)) problems.push('MRP');
  if (!(n(line.rate) >= 0)) problems.push('S.Rate');
  if (![0, 5, 12, 18, 28, 40].includes(n(line.gstPercent))) problems.push('GST %');
  return problems;
};
/** Qty x rate far away from the printed total: the quantity, rate or total was probably misread. */
const lineLooksOdd = (line) => {
  const expected = Number(line.qty) * Number(line.rate);
  const total = Number(line.totalAmount);
  return expected > 0 && total > 0 && (total / expected < 0.5 || total / expected > 1.35);
};
const localDateString = (value) => `${value.getFullYear()}-${String(value.getMonth() + 1).padStart(2, '0')}-${String(value.getDate()).padStart(2, '0')}`;
const today = localDateString(new Date());
const newImportPayment = () => ({ paid: true, paymentDate: localDateString(new Date()), mode: 'UPI', referenceNo: '' });
const missingPdfValue = (value) => value === null || value === undefined || value === '';

/** Turning icon and running time while the bill is read, so a long read does not look stuck. */
function ImportProgress() {
  const [seconds, setSeconds] = useState(0);
  useEffect(() => {
    const started = Date.now();
    const timer = window.setInterval(() => setSeconds(Math.floor((Date.now() - started) / 1000)), 1000);
    return () => window.clearInterval(timer);
  }, []);
  return (
    <span className="import-progress">
      <span className="import-progress-icon" aria-hidden="true" />
      <span role="status">Reading invoice... A scan or photo can take a few minutes.</span>
      <b aria-hidden="true">{Math.floor(seconds / 60)}:{String(seconds % 60).padStart(2, '0')}</b>
    </span>
  );
}

function SupplierDetails({ supplier, className = '' }) {
  if (!supplier) return null;
  const details = [
    ['Supplier ID', supplier.id],
    ['GSTIN', supplier.gstin],
    ['Drug licence no.', supplier.drugLicenceNo],
    ['Email', supplier.email],
  ];
  return (
    <div className={`supplier-info ${className}`}>
      {details.map(([label, value]) => (
        <div key={label}><small>{label}</small><span>{value || 'Not set'}</span></div>
      ))}
    </div>
  );
}

export default function Purchases() {
  const { hasRole } = useAuth();
  const canEdit = hasRole('ADMIN', 'MANAGER', 'STOREKEEPER');
  const canAddMedicine = hasRole('ADMIN', 'MANAGER');
  const isAdmin = hasRole('ADMIN');
  const location = useLocation();
  const navigate = useNavigate();
  const [list, setList] = useState([]);
  const [purchasePage, setPurchasePage] = useState({ page: 0, pageSize: 25, total: 0 });
  const [purchaseError, setPurchaseError] = useState('');
  const [invoicePdfError, setInvoicePdfError] = useState('');
  const [filters, setFilters] = useState({ from: '', to: '', supplierId: '', status: '', source: '', q: '', page: 0, pageSize: 25 });
  const [detail, setDetail] = useState(null);
  const [editingBill, setEditingBill] = useState(false);
  const [paymentTarget, setPaymentTarget] = useState(null);
  const [paymentForm, setPaymentForm] = useState({ amount: '', paymentDate: today, mode: 'UPI', referenceNo: '', notes: '' });
  const [purchaseReports, setPurchaseReports] = useState(null);
  const [supplierRevenue, setSupplierRevenue] = useState([]);
  const [supplierRevenueError, setSupplierRevenueError] = useState('');
  const now = new Date();
  const [revenuePeriod, setRevenuePeriod] = useState({
    year: now.getFullYear(), month: now.getMonth() + 1, interval: 'MONTHLY',
  });
  const [reportError, setReportError] = useState('');
  const [reportSupplierId, setReportSupplierId] = useState('');
  const [suppliers, setSuppliers] = useState([]);
  const [supplierError, setSupplierError] = useState('');
  const [meds, setMeds] = useState([]);
  const [stockImporting, setStockImporting] = useState(false);
  const [stockImportError, setStockImportError] = useState('');
  const [stockImportResult, setStockImportResult] = useState(null);
  const [stockImportOpen, setStockImportOpen] = useState(false);
  const [pdfFile, setPdfFile] = useState(null);
  const [pdfPreview, setPdfPreview] = useState(null);
  const [pdfSupplierId, setPdfSupplierId] = useState('');
  const [pdfDrafts, setPdfDrafts] = useState([]);
  const [pdfDraftsLoading, setPdfDraftsLoading] = useState(false);
  const [pdfDraftId, setPdfDraftId] = useState(null);
  const [pdfStockImporting, setPdfStockImporting] = useState(false);
  const [pdfDraftFileName, setPdfDraftFileName] = useState('');
  const [pdfDraftDirty, setPdfDraftDirty] = useState(false);
  const [pdfDraftMessage, setPdfDraftMessage] = useState('');
  const [importPayment, setImportPayment] = useState(newImportPayment);
  const pdfTableScrollRef = useRef(null);
  const [open, setOpen] = useState(false);
  const [h, setH] = useState({ supplierId: '', supplierInvoiceNo: '', invoiceDate: today, dueDate: '' });
  const [items, setItems] = useState([{ ...blankItem }]);
  const [invoiceTotal, setInvoiceTotal] = useState('');
  const [err, setErr] = useState('');
  const [stockRequest, setStockRequest] = useState(null);
  const [pendingStockRequest, setPendingStockRequest] = useState(null);
  const [stockRequestStockSaved, setStockRequestStockSaved] = useState(false);
  const [stockRequestResult, setStockRequestResult] = useState(null);
  const [stockRequestUpdateError, setStockRequestUpdateError] = useState('');
  const [stockRequestUpdateBusy, setStockRequestUpdateBusy] = useState(false);
  const selectedPdfSupplier = suppliers.find((supplier) => supplier.id === (pdfPreview?.supplierId || pdfSupplierId));
  const selectedReceiveSupplier = suppliers.find((supplier) => supplier.id === h.supplierId);
  const scrollPdfTable = (direction) => {
    const table = pdfTableScrollRef.current;
    if (table) table.scrollBy({ left: direction * Math.max(table.clientWidth * 0.8, 320), behavior: 'smooth' });
  };
  const manualTotals = items.reduce((totals, item) => {
    const gross = Number(item.rate || 0) * Number(item.packs || 0);
    const discount = gross * Number(item.discountPercent || 0) / 100;
    const taxable = Math.max(0, gross - discount);
    const medicine = item.medicineId === NEW_MED ? { gstPercent: item.newMed?.gstPercent } : meds.find((row) => row.id === item.medicineId);
    const tax = taxable * Number(medicine?.gstPercent || 0) / 100;
    return {
      subtotal: totals.subtotal + gross,
      discount: totals.discount + discount,
      tax: totals.tax + tax,
      total: totals.total + taxable + tax,
    };
  }, { subtotal: 0, discount: 0, tax: 0, total: 0 });

  const loadSuppliers = async () => {
    try {
      const { data } = await api.get('/suppliers');
      setSuppliers(data);
      setSupplierError('');
    } catch (x) {
      setSupplierError(errMsg(x));
    }
  };
  const loadPdfDrafts = async () => {
    setPdfDraftsLoading(true);
    try {
      const { data } = await api.get('/purchases/import/pdf/drafts');
      setPdfDrafts(data || []);
    } catch (error) {
      setStockImportError(errMsg(error));
    } finally {
      setPdfDraftsLoading(false);
    }
  };

  const loadPurchases = async (overrides = {}) => {
    setPurchaseError('');
    try {
      const { data } = await api.get('/purchases', { params: { ...filters, ...overrides, pageSize: filters.pageSize } });
      setList(data.purchases || []);
      setPurchasePage({
        page: data.page, pageSize: data.pageSize, total: data.total,
      });
    } catch (error) {
      setPurchaseError(errMsg(error));
    }
  };
  const loadSupplierRevenue = async (selection = revenuePeriod, selectedSupplierId = reportSupplierId) => {
    setSupplierRevenueError('');
    try {
      const params = { year: Number(selection.year) };
      if (selection.interval === 'MONTHLY') params.month = Number(selection.month);
      if (selectedSupplierId) params.supplierId = selectedSupplierId;
      const { data } = await api.get('/reports/purchases/supplier-revenue', { params });
      setSupplierRevenue(data);
    } catch (error) {
      setSupplierRevenueError(errMsg(error));
    }
  };
  const load = () => {
    loadPurchases();
    loadSuppliers();
    api.get('/medicines', { params: { limit: 500 } }).then((r) => setMeds(r.data)).catch((error) => setPurchaseError(errMsg(error)));
  };
  useEffect(load, []);
  useEffect(() => { loadPurchases(); }, [filters]);
  useEffect(() => { loadPurchaseReports(''); }, []);
  useEffect(() => {
    const request = location.state?.stockRequest;
    if (!request) return;
    setStockRequest(request);
    setPendingStockRequest(request);
    setStockRequestStockSaved(false);
    setStockRequestResult(null);
    setStockRequestUpdateError('');
    setErr('');
    navigate(location.pathname, { replace: true, state: null });
  }, [location.pathname, location.state, navigate]);
  useEffect(() => {
    if (!pendingStockRequest?.medicineId || !meds.length) return;
    const medicine = meds.find((item) => item.id === pendingStockRequest.medicineId);
    if (!medicine) {
      setErr(`Could not find ${pendingStockRequest.medicineName} in the active medicine catalogue.`);
      setPendingStockRequest(null);
      return;
    }
    const unitsPerPack = Math.max(1, Number(medicine.unitsPerPack || 1));
    setItems([{
      ...blankItem,
      medicineId: medicine.id,
      packs: Math.max(1, Math.ceil(Number(pendingStockRequest.requestedUnits || 1) / unitsPerPack)),
    }]);
    setOpen(true);
    setPendingStockRequest(null);
  }, [pendingStockRequest, meds]);
  const setItem = (i, p) => setItems((a) => a.map((x, j) => (j === i ? { ...x, ...p } : x)));

  const markLinkedRequestReceived = async (request = stockRequest, medicineId = request?.medicineId) => {
    if (!request?.id || !medicineId) {
      setStockRequestUpdateError('The request must be linked to a catalogue medicine before it can be marked received.');
      return;
    }
    setStockRequestUpdateBusy(true);
    setStockRequestUpdateError('');
    try {
      const { data } = await api.patch(`/stock-requests/${request.id}`, { status: 'FULFILLED', medicineId });
      setStockRequestResult(data);
      setStockRequestStockSaved(false);
    } catch (error) {
      const updateError = errMsg(error);
      try {
        const { data } = await api.get('/stock-requests/admin');
        const updated = data.find((item) => item.id === request.id);
        if (updated?.status === 'FULFILLED') {
          setStockRequestResult(updated);
          setStockRequestStockSaved(false);
          return;
        }
        setStockRequestUpdateError(updateError);
      } catch (verificationError) {
        setStockRequestUpdateError(`${updateError} Could not verify the request status: ${errMsg(verificationError)}`);
      }
    } finally {
      setStockRequestUpdateBusy(false);
    }
  };

  const applyDatePreset = (preset) => {
    const now = new Date();
    const end = localDateString(now);
    if (preset === 'today') {
      setFilters((current) => ({ ...current, from: end, to: end, page: 0 }));
      return;
    }
    if (preset === 'thisWeek') {
      const start = new Date(now);
      start.setDate(now.getDate() - ((now.getDay() + 6) % 7));
      setFilters((current) => ({ ...current, from: localDateString(start), to: end, page: 0 }));
      return;
    }
    if (preset === 'thisMonth') {
      setFilters((current) => ({
        ...current, from: localDateString(new Date(now.getFullYear(), now.getMonth(), 1)), to: end, page: 0,
      }));
      return;
    }
    if (preset === 'lastMonth') {
      setFilters((current) => ({
        ...current,
        from: localDateString(new Date(now.getFullYear(), now.getMonth() - 1, 1)),
        to: localDateString(new Date(now.getFullYear(), now.getMonth(), 0)),
        page: 0,
      }));
    }
  };

  const openPurchase = async (id) => {
    try {
      const { data } = await api.get(`/purchases/${id}`);
      setEditingBill(false);
      setDetail(data);
    } catch (error) {
      setPurchaseError(errMsg(error));
    }
  };
  const recordPayment = async (event) => {
    event.preventDefault();
    try {
      await api.post(`/purchases/${paymentTarget.id}/payments`, {
        ...paymentForm,
        amount: Number(paymentForm.amount),
      });
      const purchaseId = paymentTarget.id;
      setPaymentTarget(null);
      setPaymentForm({ amount: '', paymentDate: today, mode: 'UPI', referenceNo: '', notes: '' });
      if (detail?.purchase?.id === purchaseId) await openPurchase(purchaseId);
      await loadPurchases();
    } catch (error) {
      setPurchaseError(errMsg(error));
    }
  };
  const voidPurchase = async (purchase) => {
    const reason = window.prompt(`Enter the reason for voiding invoice ${purchase.supplierInvoiceNo}:`);
    if (!reason?.trim()) return;
    try {
      await api.post(`/purchases/${purchase.id}/void`, { reason: reason.trim() });
      await loadPurchases();
      if (detail?.purchase?.id === purchase.id) await openPurchase(purchase.id);
    } catch (error) {
      setPurchaseError(errMsg(error));
    }
  };
  const loadPurchaseReports = async (selectedSupplierId = reportSupplierId) => {
    setReportError('');
    const to = new Date();
    const from = new Date(to);
    from.setDate(from.getDate() - 29);
    const format = (value) => {
      const local = new Date(value.getTime() - value.getTimezoneOffset() * 60000);
      return local.toISOString().slice(0, 10);
    };
    try {
      const params = { from: format(from), to: format(to) };
      if (selectedSupplierId) params.supplierId = selectedSupplierId;
      const [summary, daily, monthly, vendors] = await Promise.all([
        api.get('/reports/purchases/summary', { params: selectedSupplierId ? { supplierId: selectedSupplierId } : {} }),
        api.get('/reports/purchases/daily', { params }),
        api.get('/reports/purchases/monthly', { params }),
        api.get('/reports/purchases/vendor-wise', { params }),
      ]);
      setPurchaseReports({ summary: summary.data, daily: daily.data, monthly: monthly.data, vendors: vendors.data });
    } catch (error) {
      setReportError(errMsg(error));
    }
  };

  const downloadInvoicePdf = async (purchase) => {
    setInvoicePdfError('');
    try {
      const { data } = await api.get(`/purchases/${purchase.id}/invoice-pdf`, { responseType: 'blob' });
      const url = URL.createObjectURL(data);
      const link = document.createElement('a');
      link.href = url;
      link.download = `invoice-${purchase.supplierInvoiceNo || purchase.id}.pdf`;
      document.body.appendChild(link);
      link.click();
      link.remove();
      window.setTimeout(() => URL.revokeObjectURL(url), 1000);
    } catch (error) {
      setInvoicePdfError(errMsg(error));
    }
  };

  const previewSupplierPdf = async (file, supplierId = pdfSupplierId) => {
    if (!file || !supplierId) return;
    setStockImportError('');
    setPdfDraftId(null);
    setPdfDraftFileName('');
    setPdfDraftDirty(false);
    setPdfDraftMessage('');
    setPdfPreview(null);
    setStockImporting(true);
    const formData = new FormData();
    formData.append('file', file);
    formData.append('supplierId', supplierId);
    try {
      const { data } = await api.post('/purchases/import/pdf/preview', formData);
      setPdfPreview(data);
    } catch (error) {
      setStockImportError(errMsg(error));
    } finally {
      setStockImporting(false);
    }
  };

  const openPdfDraft = async (id) => {
    setStockImportError('');
    setPdfDraftMessage('');
    setStockImporting(true);
    try {
      const { data } = await api.get(`/purchases/import/pdf/drafts/${id}`);
      setPdfSupplierId(data.supplierId);
      setPdfFile(null);
      setPdfDraftId(data.id);
      setPdfDraftFileName(data.fileName);
      setPdfDraftDirty(false);
      setPdfPreview(data.preview);
    } catch (error) {
      setStockImportError(errMsg(error));
    } finally {
      setStockImporting(false);
    }
  };

  const deletePdfDraft = async (draft) => {
    if (!window.confirm(`Delete the saved invoice draft for ${draft.supplierName}?`)) return;
    setStockImportError('');
    setStockImporting(true);
    try {
      await api.delete(`/purchases/import/pdf/drafts/${draft.id}`);
      setPdfDrafts((current) => current.filter((item) => item.id !== draft.id));
    } catch (error) {
      setStockImportError(errMsg(error));
    } finally {
      setStockImporting(false);
    }
  };

  const downloadPdfDraft = async () => {
    if (!pdfDraftId) return;
    setStockImportError('');
    try {
      const { data } = await api.get(`/purchases/import/pdf/drafts/${pdfDraftId}/file`, { responseType: 'blob' });
      const url = URL.createObjectURL(data);
      const link = document.createElement('a');
      link.href = url;
      link.download = pdfDraftFileName || 'supplier-invoice.pdf';
      document.body.appendChild(link);
      link.click();
      link.remove();
      window.setTimeout(() => URL.revokeObjectURL(url), 1000);
    } catch (error) {
      setStockImportError(errMsg(error));
    }
  };

  const updatePdfInvoice = (field, value) => {
    if (pdfDraftId) setPdfDraftDirty(true);
    setPdfDraftMessage('');
    setPdfPreview((current) => current && ({
      ...current,
      invoice: {
        ...current.invoice,
        [field]: value,
        ...(field === 'reviewConfirmed' ? {} : { reviewConfirmed: false }),
      },
    }));
  };

  const updatePdfLine = (index, field, value) => {
    if (pdfDraftId) setPdfDraftDirty(true);
    setPdfDraftMessage('');
    setPdfPreview((current) => current && ({
      ...current,
      invoice: {
        ...current.invoice,
        reviewConfirmed: false,
        lines: current.invoice.lines.map((line, lineIndex) => (
          lineIndex === index ? { ...line, [field]: value } : line
        )),
      },
    }));
  };

  const addPdfLine = () => {
    if (pdfDraftId) setPdfDraftDirty(true);
    setPdfDraftMessage('');
    setPdfPreview((current) => current && ({
      ...current,
      invoice: {
        ...current.invoice,
        reviewConfirmed: false,
        lines: [...current.invoice.lines, { ...blankPdfLine }],
      },
    }));
  };

  const removePdfLine = (index) => {
    if (pdfDraftId) setPdfDraftDirty(true);
    setPdfDraftMessage('');
    setPdfPreview((current) => current && ({
      ...current,
      invoice: {
        ...current.invoice,
        reviewConfirmed: false,
        lines: current.invoice.lines.filter((_, lineIndex) => lineIndex !== index),
      },
    }));
  };

  const importReviewedPdf = async () => {
    if (!pdfPreview?.invoice || (!pdfFile && !pdfDraftId)) return;
    setStockImportError('');
    setStockImportResult(null);
    setStockImporting(true);
    setPdfStockImporting(true);
    try {
      let data;
      if (pdfDraftId) {
        // an older saved draft: keep its latest edits, then save it as an invoice
        await api.put(`/purchases/import/pdf/drafts/${pdfDraftId}`, pdfPreview.invoice);
        ({ data } = await api.post(`/purchases/import/pdf/drafts/${pdfDraftId}/import`, null, { params: { addStock: true } }));
      } else {
        const formData = new FormData();
        formData.append('supplierId', pdfSupplierId);
        formData.append('invoice', new Blob([JSON.stringify(pdfPreview.invoice)], { type: 'application/json' }));
        formData.append('file', pdfFile);
        ({ data } = await api.post('/purchases/import/pdf', formData, { params: { addStock: true } }));
      }
      // the invoice is saved from here on: a payment problem must not make the user import the bill again
      let paymentError = '';
      let paidAmount = 0;
      if (importPayment.paid) {
        try {
          const amount = Math.round(Number(data.total) * 100) / 100;
          await api.post(`/purchases/${data.id}/payments`, {
            amount, paymentDate: importPayment.paymentDate, mode: importPayment.mode,
            referenceNo: importPayment.referenceNo.trim(), notes: '',
          });
          paidAmount = amount;
        } catch (error) {
          paymentError = errMsg(error);
        }
      }
      setStockImportOpen(false);
      setPdfFile(null);
      setPdfPreview(null);
      setPdfDraftId(null);
      setPdfDraftFileName('');
      setPdfDraftDirty(false);
      setPdfDraftMessage('');
      setStockImportResult({ ...data, paidAmount });
      if (paymentError) setStockImportError(`Invoice ${data.supplierInvoiceNo} was saved, but its payment was not recorded: ${paymentError} Do not import it again; use Payment in the list below.`);
      loadPdfDrafts();
      try {
        const [purchasesResponse, medicinesResponse] = await Promise.all([
          api.get('/purchases', { params: filters }),
          api.get('/medicines', { params: { limit: 500 } }),
        ]);
        setList(purchasesResponse.data.purchases || []);
        setPurchasePage(purchasesResponse.data);
        setMeds(medicinesResponse.data);
      } catch (error) {
        setStockImportError(`Invoice was saved, but the page could not refresh: ${errMsg(error)}`);
      }
    } catch (error) {
      setStockImportError(errMsg(error));
    } finally {
      setPdfStockImporting(false);
      setStockImporting(false);
    }
  };

  const pdfInvoice = pdfPreview?.invoice;

  const fillGst = () => setPdfPreview((current) => ({
    ...current,
    invoice: { ...current.invoice, lines: current.invoice.lines.map((line) => (missingPdfValue(line.gstPercent) ? { ...line, gstPercent: 5 } : line)) },
  }));
  const suggestedSupplier = suppliers.find((supplier) => supplier.id === pdfPreview?.suggestedSupplierId);
  const switchToSuggestedSupplier = () => {
    setPdfSupplierId(suggestedSupplier.id);
    setPdfPreview((current) => ({
      ...current, supplierId: suggestedSupplier.id, supplierName: suggestedSupplier.name, supplierWarning: null, suggestedSupplierId: null,
    }));
  };

  const handlePdfImportClick = () => {
    setStockImportError('');
    const oddRows = pdfInvoice.lines.map((line, index) => (lineLooksOdd(line) ? `Row ${index + 1}: ${line.itemName}` : null)).filter(Boolean);
    if (oddRows.length
      && !window.confirm(`Qty, S.Rate and Total Amount do not fit together:\n${oddRows.join('\n')}\n\nA wrong Qty puts wrong stock into the catalogue. Have you checked these rows on the paper bill?`)) return;
    if (pdfPreview?.supplierWarning
      && !window.confirm(`${pdfPreview.supplierWarning}\n\nSave it under ${pdfPreview.supplierName} anyway?`)) return;
    importReviewedPdf();
  };

  const medicineByKey = new Map(meds.map((medicine) => [medicineKey(medicine.brandName), medicine]));
  const knownMedicine = (line) => medicineByKey.get(medicineKey(line.itemName));
  const stockProblems = (pdfInvoice?.lines || []).map((line, index) => ({ row: index + 1, name: line.itemName, list: lineStockProblems(line, knownMedicine(line)) }))
    .filter((line) => line.list.length);
  const noExpiryLines = (pdfInvoice?.lines || []).map((line, index) => ({ row: index + 1, name: line.itemName, empty: !line.expiryDate }))
    .filter((line) => line.empty);
  const billProblems = pdfInvoice ? [
    !pdfInvoice.invoiceNo?.trim() && 'Invoice number', !pdfInvoice.invoiceDate && 'Invoice date',
    !(Number(pdfInvoice.grandTotal) > 0) && 'Grand Total', importPayment.paid && !importPayment.paymentDate && 'Payment date',
  ].filter(Boolean) : [];
  // rows the reader was unsure about, taken from its messages: "Row 3 (...)" and "row(s) 2, 5"
  const rowsToCheck = [...new Set((pdfInvoice?.ocrWarnings || []).flatMap((warning) => [
    ...(warning.match(/^Row (\d+)/)?.slice(1) || []), ...(warning.match(/row\(s\) ([\d, ]+)/)?.[1].split(',') || []),
  ]).map(Number).filter(Boolean))].sort((a, b) => a - b);
  const newMedicineCount = new Set((pdfInvoice?.lines || []).filter((line) => line.itemName && !knownMedicine(line))
    .map((line) => medicineKey(line.itemName))).size;
  const stockNote = (line) => {
    const units = ((Number(line.qty) || 0) + (Number(line.freeQty) || 0)) * Number(line.unitsPerPack);
    return `${knownMedicine(line) ? 'In catalogue' : 'New medicine'}${units > 0 ? ` · adds ${units} units` : ''}`;
  };

  const updatePdfLineField = (index, line, field, type = 'text') => (
    <input
      list={field === 'itemName' ? 'catalogue-medicine-names' : undefined}
      type={type}
      step={type === 'number' ? 'any' : undefined}
      value={line[field] ?? ''}
      aria-label={`Line ${index + 1} ${field}`}
      className={(missingPdfValue(line[field]) && field !== 'freeQty')
        || (['qty', 'rate', 'totalAmount'].includes(field) && lineLooksOdd(line)) ? 'pdf-ocr-missing' : ''}
      title={missingPdfValue(line[field]) ? 'Not read from the invoice. Verify or enter it from the invoice.' : undefined}
      onChange={(event) => updatePdfLine(index, field, event.target.value)}
    />
  );

  const submit = async (e) => {
    e.preventDefault(); setErr('');
    if (stockRequest && !stockRequest.medicineId) {
      setErr('Create this medicine in the catalogue before recording its supplier stock.');
      return;
    }
    if (stockRequest && !items.some((item) => item.medicineId === stockRequest.medicineId)) {
      setErr(`Add ${stockRequest.medicineName} to this supplier invoice to complete the stock request.`);
      return;
    }
    try {
      // create any "new medicine" lines in the catalogue first, then use their ids
      const resolved = [];
      // the same medicine can appear on several bill lines (different batches): create it once and reuse it
      const norm = (v) => String(v || '').trim().toLowerCase().replace(/\s+/g, ' ');
      const createdIds = {};
      for (const line of items) {
        if (line.medicineId !== NEW_MED) { resolved.push(line); continue; }
        const nm = line.newMed;
        const key = norm(nm.brandName);
        const existing = meds.find((m) => norm(m.brandName) === key && Number(m.unitsPerPack) === Number(nm.unitsPerPack))
          || meds.find((m) => norm(m.brandName) === key);
        const reuseId = createdIds[key] || existing?.id;
        if (reuseId) { resolved.push({ ...line, medicineId: reuseId, _hsn: nm.hsnCode || null }); continue; }
        const { data: created } = await api.post('/medicines', {
          brandName: nm.brandName.trim(), genericName: nm.genericName || null, manufacturer: null,
          dosageForm: nm.dosageForm || 'Tablet', unitsPerPack: +nm.unitsPerPack, hsnCode: nm.hsnCode || null,
          gstPercent: +nm.gstPercent, schedule: nm.schedule || 'OTC', storage: 'ROOM', reorderLevel: 0,
          barcode: null, patientGroup: null, dosingRules: [],
        });
        createdIds[key] = created.id;
        resolved.push({ ...line, medicineId: created.id, _hsn: nm.hsnCode || null });
      }
      await api.post('/purchases/grn', {
        ...h,
        dueDate: h.dueDate || null,
        items: resolved.map(({ newMed, _hsn, ...i }) => ({
          ...i, packs: +i.packs, freePacks: +i.freePacks, rate: +i.rate, mrp: +i.mrp,
          discountPercent: Number(i.discountPercent || 0), mfgDate: i.mfgDate || null,
          hsnCode: _hsn || meds.find((medicine) => medicine.id === i.medicineId)?.hsnCode || null,
        })),
      });
      api.get('/medicines', { params: { limit: 500 } }).then((r) => setMeds(r.data)).catch(() => {});
      setOpen(false); setItems([{ ...blankItem }]); setInvoiceTotal(''); load();
      if (stockRequest) {
        setStockRequestStockSaved(true);
        await markLinkedRequestReceived(stockRequest, stockRequest.medicineId);
      }
    } catch (x) { setErr(errMsg(x)); }
  };

  return (
    <>
      <div className="head">
        <h1>Import Supplier Invoices</h1>
        <div className="row">
          {canEdit && (
            <>
              <button className="btn" onClick={() => {
                setStockImportError('');
                setStockImportResult(null);
                setPdfFile(null);
                setPdfPreview(null);
                setPdfSupplierId('');
                setPdfDraftId(null);
                setPdfDraftFileName('');
                setPdfDraftDirty(false);
                setPdfDraftMessage('');
                setImportPayment(newImportPayment());
                setStockImportOpen(true);
                loadPdfDrafts();
              }}>
                Import stock
              </button>
            </>
          )}
          {canEdit && <button className="btn" onClick={() => { setErr(''); setOpen(true); }}>Manual stock entry</button>}
        </div>
      </div>
      <div className="pur-kpis">
        <div className="pur-kpi"><span className="pur-kpi-ico ok">&#8377;</span><div><small>Bought today</small><b>{purchaseReports ? money(purchaseReports.summary.today) : '—'}</b></div></div>
        <div className="pur-kpi"><span className="pur-kpi-ico ok">&#9783;</span><div><small>Bought this month</small><b>{purchaseReports ? money(purchaseReports.summary.month) : '—'}</b></div></div>
        <div className="pur-kpi"><span className="pur-kpi-ico warn">&#9201;</span><div><small>To pay suppliers</small><b>{purchaseReports ? money(purchaseReports.summary.outstanding) : '—'}</b></div></div>
        <div className={`pur-kpi${purchaseReports?.summary?.overdueInvoices ? ' bad' : ''}`}><span className="pur-kpi-ico bad">!</span><div><small>Overdue invoices</small><b>{purchaseReports ? purchaseReports.summary.overdueInvoices : '—'}</b></div></div>
      </div>
      {stockRequest && (
        <div className={`alert ${stockRequestResult ? 'ok' : stockRequestStockSaved ? 'warn' : ''}`} role="status">
          <b>Staff stock request: {stockRequest.medicineName}</b>
          {stockRequestResult ? (
            <p>
              Stock is recorded and the request is marked received.
              {stockRequestResult.smsNotificationStatus === 'SUBMITTED' ? ' Availability SMS queued.' : stockRequestResult.smsNotificationStatus === 'NOT_CONFIGURED' ? ' SMS is not configured; stock is available for invoice generation.' : stockRequestResult.smsNotificationStatus === 'MISSING_PHONE' ? ' No mobile number was provided for SMS.' : stockRequestResult.smsNotificationStatus === 'FAILED' ? ' SMS delivery failed; retry it from the Dashboard.' : ''}
            </p>
          ) : stockRequestStockSaved ? (
            <>
              <p>Stock has been saved. Do not enter the supplier invoice again. Retry marking the request received to notify staff.</p>
              {stockRequestUpdateError && <p>{stockRequestUpdateError}</p>}
              <button className="btn sm" disabled={stockRequestUpdateBusy}
                onClick={() => markLinkedRequestReceived(stockRequest, stockRequest.medicineId)}>
                {stockRequestUpdateBusy ? 'Updating request...' : 'Retry received status and SMS'}
              </button>
            </>
          ) : stockRequest.medicineId ? (
            <>
              <p>Enter the supplier invoice, batch expiry, packs received, purchase rate, and MRP per pack. Saving creates the branch stock batch used for invoice generation and then sends the availability SMS.</p>
              <button className="btn sm" onClick={() => { setErr(''); setOpen(true); }}>Enter received stock</button>
            </>
          ) : (
            <>
              <p>This medicine is not in the catalogue yet. Create it first and set its units per pack; you will return here to enter the supplier invoice, quantity, and MRP.</p>
              {canAddMedicine
                ? <button className="btn sm" onClick={() => navigate('/medicines', { state: { openMedicineForm: true, stockRequest } })}>Create medicine and continue</button>
                : <p>An Admin or Manager must create this medicine before stock can be recorded.</p>}
            </>
          )}
        </div>
      )}
      <div className="import-help">Record what you buy from suppliers: import a PDF or photo of the bill, or type the stock in yourself. Check every line before it is added to stock.</div>
      {supplierError && <div className="alert err" role="alert">{supplierError} <button className="link" onClick={() => navigate('/suppliers')}>Open suppliers</button></div>}
      {stockImportError && !stockImportOpen && <div className="alert err" role="alert">{stockImportError}</div>}
      {stockImportResult && (
        <div className={`alert ${stockImportResult.stockReceived === false || stockImportResult.stockReceiveWarning ? 'warn' : 'ok'}`} role="status">
          <b>{stockImportResult.stockReceived === false ? 'Invoice saved to the database.' : `Invoice ${stockImportResult.supplierInvoiceNo} received from ${stockImportResult.supplierName}.`}</b>
          {stockImportResult.stockReceiveWarning && <div>{stockImportResult.stockReceiveWarning}</div>}
          <div>{stockImportResult.stockReceived === false
            ? (stockImportResult.paidAmount > 0
              ? `${money(stockImportResult.paidAmount)} recorded as paid. No stock was added.`
              : 'No stock was added. The bill is unpaid; use Payment in the list below when you pay it.')
            : `${stockImportResult.items?.length || 0} line items · Total ${money(stockImportResult.total)}. Stock is now in the medicine catalogue and POS.${stockImportResult.paidAmount > 0 ? ` ${money(stockImportResult.paidAmount)} recorded as paid.` : ''}`}</div>
          <button className="link" onClick={() => navigate(`/suppliers?supplierId=${encodeURIComponent(stockImportResult.supplierId)}`)}>View this supplier's invoices</button>
        </div>
      )}
      {purchaseError && <div className="alert err" role="alert">{purchaseError}</div>}
      <section className="panel">
        <div className="scroll">
          <table className="tbl">
            <thead><tr><th>Invoice date</th><th>Received</th><th>Supplier</th><th>Supplier phone</th><th>Invoice no.</th><th>Representative</th><th>Salesman mobile</th><th>ED Order</th><th className="num">Items</th><th className="num">Net amount</th><th className="num">Paid</th><th className="num">Balance</th><th>Payment</th><th>Source</th><th>Entered by</th><th>Actions</th></tr></thead>
            <tbody>
              {list.map((g) => (
                <tr key={g.id}>
                  <td>{date(g.invoiceDate || g.receivedDate || g.createdAt)}</td><td>{date(g.receivedDate || g.createdAt)}</td><td className="pur-supplier">{g.supplierName}</td><td>{g.supplierPhone || '—'}</td><td><b className="pur-inv">{g.supplierInvoiceNo}</b></td>
                  <td>{[g.representativeCode, g.representativeName].filter(Boolean).join(' - ') || '—'}</td><td>{g.salesmanMobile || '—'}</td><td>{g.edOrderNo || '—'}</td>
                  <td className="num">{g.items?.length || 0}</td><td className="num">{money(g.total)}</td><td className="num">{money(g.amountPaid || 0)}</td>
                  <td className={`num pur-balance${Number(g.total || 0) - Number(g.amountPaid || 0) > 0.005 ? ' due' : ' clear'}`}>{money(Number(g.total || 0) - Number(g.amountPaid || 0))}</td><td><span className={`badge ${g.status === 'VOIDED' ? 'RECALLED' : g.paymentStatus || 'UNPAID'}`}>{g.status === 'VOIDED' ? 'VOIDED' : g.paymentStatus || 'UNPAID'}</span></td>
                  <td>{g.source === 'EXCEL_IMPORT' ? 'Excel' : g.source === 'PDF_IMPORT' ? 'PDF' : 'Manual'}{g.stockReceived === false && g.status !== 'VOIDED' && <span className="badge OPEN" title="Saved before stock was added automatically. Void this bill and import it again to add its stock.">No stock added</span>}{needsExpiry(g) && <span className="badge OPEN" title="Open the bill and press Edit bill to add the expiry.">Add expiry</span>}{g.status === 'VOIDED' && <span className="badge RECALLED">Voided</span>}</td><td>{g.createdBy}</td>
                  <td className="row"><button className="link" onClick={() => openPurchase(g.id)}>View</button>
                    {canEdit && g.status === 'ACTIVE' && Number(g.amountPaid || 0) < Number(g.total || 0) && <button className="link" onClick={() => { setPaymentTarget(g); setPaymentForm({ amount: (Number(g.total || 0) - Number(g.amountPaid || 0)).toFixed(2), paymentDate: today, mode: 'UPI', referenceNo: '', notes: '' }); }}>Payment</button>}
                    {isAdmin && g.status === 'ACTIVE' && <button className="link" onClick={() => voidPurchase(g)}>Void</button>}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
          {!list.length && <Empty>No purchases match these filters.</Empty>}
        </div>
        <div className="row pagination">
          <span>{purchasePage.total ? `Showing ${purchasePage.page * purchasePage.pageSize + 1}-${Math.min((purchasePage.page + 1) * purchasePage.pageSize, purchasePage.total)} of ${purchasePage.total}` : 'No invoices'}</span>
          <label className="f">Rows<select value={filters.pageSize} onChange={(e) => setFilters({ ...filters, pageSize: Number(e.target.value), page: 0 })}><option value="25">25</option><option value="50">50</option><option value="100">100</option></select></label>
          <button className="btn ghost sm" disabled={filters.page === 0} onClick={() => setFilters({ ...filters, page: filters.page - 1 })}>Previous</button>
          <button className="btn ghost sm" disabled={(filters.page + 1) * purchasePage.pageSize >= purchasePage.total} onClick={() => setFilters({ ...filters, page: filters.page + 1 })}>Next</button>
        </div>
      </section>

      {detail?.purchase && (
        <Modal title={`Purchase ${detail.purchase.supplierInvoiceNo}`} wide scrollable onClose={() => setDetail(null)}>
          {editingBill && (
            <EditBill purchase={detail.purchase} suppliers={suppliers} onCancel={() => setEditingBill(false)}
              onSaved={async () => { await openPurchase(detail.purchase.id); await loadPurchases(); }} />
          )}
          {!editingBill && <>
          {hasRole('ADMIN', 'MANAGER') && canEditBill(detail.purchase) && (
            <button type="button" className="btn" onClick={() => setEditingBill(true)}>Edit bill</button>
          )}
          <div className="purchase-detail-summary">
            {needsExpiry(detail.purchase) && <div className="alert warn">Some medicines have no expiry, because it was not on the bill. Check the medicine pack, press Edit bill and add it. It can also be added in Generate Medical Bills, when the medicine is first sold.</div>}
            {detail.purchase.stockReceived === false && detail.purchase.status !== 'VOIDED' && <div className="alert warn">This bill was saved without stock. To add its stock, void it and import the bill again.</div>}
            {detail.purchase.stockReceiveWarning && detail.purchase.status !== 'VOIDED' && detail.purchase.stockReceived !== false && <div className="alert warn">{detail.purchase.stockReceiveWarning}</div>}
            <p><b>{detail.purchase.supplierName}</b> · Invoice date {date(detail.purchase.invoiceDate)} · Received {date(detail.purchase.receivedDate)}</p>
            <p>Supplier GSTIN {detail.purchase.supplierGstin || '—'} · Supplier phone {detail.purchase.supplierPhone || '—'} · Licence {detail.purchase.supplierDrugLicenceNo || '—'}</p>
            <p>Customer code {detail.purchase.customerCode || '—'} · Due date {date(detail.purchase.dueDate)}</p>
            <p>Representative {detail.purchase.representativeCode ? `${detail.purchase.representativeCode} - ` : ''}{detail.purchase.representativeName || '—'} · Salesman mobile {detail.purchase.salesmanMobile || '—'} · ED Order {detail.purchase.edOrderNo || '—'}</p>
            <p>Subtotal {money(detail.purchase.subtotal)} · Discount {money(detail.purchase.discountAmount)} · CGST {money(detail.purchase.cgstAmount)} · SGST {money(detail.purchase.sgstAmount)} · IGST {money(detail.purchase.igstAmount)} · Total <b>{money(detail.purchase.total)}</b></p>
            <p>Paid {money(detail.purchase.amountPaid)} · Outstanding {money(Number(detail.purchase.total || 0) - Number(detail.purchase.amountPaid || 0))} · {detail.purchase.paymentStatus}</p>
             {detail.purchase.invoiceDocumentId && (
               <button type="button" className="btn ghost" onClick={() => downloadInvoicePdf(detail.purchase)}>
                 Download original invoice PDF
               </button>
             )}
             {invoicePdfError && <div className="alert err" role="alert">{invoicePdfError}</div>}
          </div>
          <div className="scroll">
            <table className="tbl"><thead><tr><th>Medicine</th><th>Pack</th><th>Batch</th><th>Expiry</th><th className="num">Invoice Qty + free</th><th className="num">Stock units</th><th className="num">S.Rate</th><th className="num">Cost per unit</th><th className="num">Old MRP</th><th className="num">New MRP</th><th className="num">GST</th><th className="num">Line total</th></tr></thead>
              <tbody>{detail.purchase.items?.map((item, index) => <tr key={`${item.batchNo}-${index}`}><td>{item.medicineName || item.supplierItemName || '—'}</td><td>{item.pack || '—'}</td><td>{item.batchNo || '—'}</td><td>{item.expiryDate ? date(item.expiryDate) : <MissingExpiry />}</td><td className="num">{item.packs || item.qty || 0} + {item.freePacks || item.freeQty || 0} free</td><td className="num">{Number(item.qty || 0) + Number(item.freeQty || 0)}</td><td className="num">{item.saleRate != null || item.rate != null ? money(item.saleRate ?? item.rate) : '—'}</td><td className="num">{item.effectiveUnitCost != null ? money(item.effectiveUnitCost) : '—'}</td><td className="num">{item.oldMrp != null ? money(item.oldMrp) : '—'}</td><td className="num">{item.mrp != null ? money(item.mrp) : '—'}</td><td className="num">{item.gstPercent != null ? `${item.gstPercent}%` : '—'}</td><td className="num">{item.lineTotal != null ? money(item.lineTotal) : '—'}</td></tr>)}</tbody>
            </table>
          </div>
          <h3>Payments</h3>
          <div className="scroll"><table className="tbl"><thead><tr><th>Date</th><th>Method</th><th>Reference</th><th>Notes</th><th className="num">Amount</th><th>Entered by</th>{isAdmin && <th />}</tr></thead>
            <tbody>{detail.payments?.map((item) => <tr key={item.id}><td>{date(item.paymentDate)}</td><td>{item.mode}</td><td>{item.referenceNo || '—'}</td><td>{item.notes || '—'}</td><td className="num">{money(item.amount)}</td><td>{item.enteredBy}</td>{isAdmin && <td><button className="link" onClick={async () => {
              try {
                await api.delete(`/purchases/${detail.purchase.id}/payments/${item.id}`);
                await openPurchase(detail.purchase.id);
                await loadPurchases();
              } catch (error) {
                setPurchaseError(errMsg(error));
              }
            }}>Remove</button></td>}</tr>)}</tbody>
          </table></div>
          </>}
        </Modal>
      )}

      {paymentTarget && (
        <Modal title={`Record payment · ${paymentTarget.supplierInvoiceNo}`} onClose={() => setPaymentTarget(null)}>
          {purchaseError && <div className="alert err">{purchaseError}</div>}
          <form className="form" onSubmit={recordPayment}>
            <Field label="Amount"><input type="number" min="0.01" step="0.01" required value={paymentForm.amount} onChange={(e) => setPaymentForm({ ...paymentForm, amount: e.target.value })} /></Field>
            <Field label="Payment date"><input type="date" required max={today} value={paymentForm.paymentDate} onChange={(e) => setPaymentForm({ ...paymentForm, paymentDate: e.target.value })} /></Field>
            <Field label="Method"><select value={paymentForm.mode} onChange={(e) => setPaymentForm({ ...paymentForm, mode: e.target.value })}><option value="CASH">Cash</option><option value="UPI">UPI</option><option value="BANK_TRANSFER">Bank transfer</option><option value="CHEQUE">Cheque</option><option value="OTHER">Other</option></select></Field>
            <Field label="Reference no."><input placeholder="Auto-generated if left blank" value={paymentForm.referenceNo} onChange={(e) => setPaymentForm({ ...paymentForm, referenceNo: e.target.value })} /></Field>
            <Field label="Notes" full><input placeholder="Auto-filled as Paid-date if left blank" value={paymentForm.notes} onChange={(e) => setPaymentForm({ ...paymentForm, notes: e.target.value })} /></Field>
            <div className="full"><button className="btn">Save payment</button></div>
          </form>
        </Modal>
      )}

      {stockImportOpen && (
        <Modal title="Import supplier stock invoice" wide scrollable
          onClose={() => {
            if (stockImporting) return;
            if (pdfPreview?.invoice && (!pdfDraftId || pdfDraftDirty)
              && !window.confirm('Close and discard this unsaved invoice review?')) return;
            setStockImportOpen(false);
          }}>
          {stockImportError && <div className="alert err" role="alert">{stockImportError}</div>}
          <form onSubmit={(event) => event.preventDefault()} className="stack">
            {!pdfPreview && pdfDrafts.length > 0 && (
              <section className="import-resolution-panel">
                <div className="row">
                  <b>Saved supplier invoice drafts</b>
                  <span className="grow" />
                  <button type="button" className="btn ghost sm"
                    disabled={pdfDraftsLoading || stockImporting} onClick={loadPdfDrafts}>
                    {pdfDraftsLoading ? 'Refreshing...' : 'Refresh'}
                  </button>
                </div>
                {pdfDraftsLoading && <p className="muted">Loading saved drafts...</p>}
                {!pdfDraftsLoading && pdfDrafts.map((draft) => (
                  <div className="row" key={draft.id}>
                    <span className="grow">
                      <b>{draft.supplierName}</b> · Invoice {draft.invoiceNo || 'number not detected'}
                      <small>{draft.lineCount} lines · Updated {draft.updatedAt?.replace('T', ' ').slice(0, 16) || 'recently'}</small>
                    </span>
                    <button type="button" className="btn ghost sm" disabled={stockImporting}
                      onClick={() => openPdfDraft(draft.id)}>Continue editing</button>
                    <button type="button" className="btn ghost sm" disabled={stockImporting}
                      onClick={() => deletePdfDraft(draft)}>Delete</button>
                  </div>
                ))}
              </section>
            )}
            <Field label="Select supplier" full>
              <select required value={pdfSupplierId} onChange={(event) => {
                const supplierId = event.target.value;
                setPdfSupplierId(supplierId);
                setPdfDraftId(null);
                setPdfDraftFileName('');
                setPdfDraftDirty(false);
                setPdfDraftMessage('');
                setPdfPreview(null);
                if (supplierId && pdfFile) previewSupplierPdf(pdfFile, supplierId);
              }} disabled={stockImporting || Boolean(pdfDraftId) || Boolean(pdfPreview)}>
                <option value="">Select a supplier</option>
                {suppliers.map((supplier) => (
                  <option key={supplier.id} value={supplier.id}>
                    {supplier.name}{supplier.gstin ? ` · ${supplier.gstin}` : ''}
                  </option>
                ))}
              </select>
            </Field>
            <Field label="Supplier invoice (PDF or photo)" full>
              <input type="file" accept=".pdf,.jpg,.jpeg,.png,.bmp,.tif,.tiff,.gif" required={!pdfDraftId}
                disabled={stockImporting || !pdfSupplierId || Boolean(pdfDraftId)} onChange={(event) => {
                const file = event.target.files?.[0] || null;
                setPdfFile(file);
                setPdfPreview(null);
                setPdfDraftId(null);
                setPdfDraftFileName('');
                setPdfDraftDirty(false);
                setPdfDraftMessage('');
                setStockImportError('');
                if (file && pdfSupplierId) previewSupplierPdf(file, pdfSupplierId);
              }} />
            </Field>
            {pdfDraftId && (
              <div className="alert">
                Editing saved draft <b>{pdfDraftFileName}</b>. No stock has been added.
                {' '}<button type="button" className="link" onClick={downloadPdfDraft}>Download original invoice</button>
              </div>
            )}
            {pdfDraftMessage && <div className="alert ok" role="status">{pdfDraftMessage}</div>}
            {pdfDraftId && pdfDraftDirty && (
              <div className="alert warn" role="status">You have unsaved edits. They are kept when you save the invoice.</div>
            )}
            <p className="import-help">Choose the supplier, then the bill. Check the lines and press Save: the stock is added for you.</p>
            <div className="row">
              <span className="grow" />
              {stockImporting && !pdfPreview && <ImportProgress />}
            </div>
            {pdfPreview && pdfInvoice && (
              <div className="import-resolution-panel">
                {pdfPreview.supplierWarning && (
                  <div className="alert err" role="alert">
                    <b>{pdfPreview.supplierWarning}</b>{' '}
                    {suggestedSupplier
                      ? <button type="button" className="btn sm" disabled={stockImporting} onClick={switchToSuggestedSupplier}>Switch to {suggestedSupplier.name}</button>
                      : 'If that is right, add the supplier on Supplier Registration first, then import this bill under it.'}
                  </div>
                )}
                {pdfPreview.duplicateInvoice && (
                  <div className="alert err">Invoice {pdfInvoice.invoiceNo} from {pdfPreview.supplierName} has already been imported. This invoice cannot add stock twice.</div>
                )}
                <div className="form purchase-invoice-fields">
                  <Field label="Invoice number"><input value={pdfInvoice.invoiceNo || ''}
                    onChange={(event) => updatePdfInvoice('invoiceNo', event.target.value)} /></Field>
                  <Field label="Invoice date"><input type="date" value={pdfInvoice.invoiceDate || ''}
                    onChange={(event) => updatePdfInvoice('invoiceDate', event.target.value)} /></Field>
                </div>
                <div className="alert warn">
                  <b>{rowsToCheck.length
                    ? `Check ${rowsToCheck.length === 1 ? 'row' : 'rows'} ${rowsToCheck.join(', ')} with the paper bill (marked in yellow).`
                    : 'Compare the lines with the paper bill before saving.'}</b>
                  {pdfInvoice.ocrWarnings?.length > 0 && (
                    <details className="import-details">
                      <summary>Show details</summary>
                      <ul className="import-problem-list">{pdfInvoice.ocrWarnings.map((warning) => <li key={warning}>{warning}</li>)}</ul>
                    </details>
                  )}
                </div>
                <div className="pdf-table-scroll-toolbar">
                  <p>Units / pack = tablets in one strip. Use 1 for a bottle, tube or injection.</p>
                  <div className="pdf-table-scroll-controls">
                    <button type="button" className="btn ghost sm" onClick={() => scrollPdfTable(-1)}>Scroll left</button>
                    <button type="button" className="btn ghost sm" onClick={() => scrollPdfTable(1)}>Scroll right</button>
                  </div>
                </div>
                <div className="pdf-import-table-scroll" ref={pdfTableScrollRef}>
                  <table className="tbl pdf-import-table">
                    <thead><tr>{supplierPdfReviewColumns.map((column) => (
                      <th key={column.field} className={column.className || ''}>{column.label}</th>
                    ))}</tr></thead>
                    <tbody>
                      {pdfInvoice.lines.map((line, index) => (
                        <tr key={index} className={rowsToCheck.includes(index + 1) ? 'pdf-row-check' : ''}>
                          {supplierPdfReviewColumns.map((column) => (
                            <td key={column.field} className={column.className || ''}>
                              {updatePdfLineField(index, line, column.field, column.type)}
                              {column.field === 'expiryDate' && !line.expiryDate && <small className="pdf-stock-note">Not on bill</small>}
                              {column.field === 'itemName' && <small className="pdf-stock-note">{stockNote(line)}</small>}
                            </td>
                          ))}
                        </tr>
                      ))}
                    </tbody>
                    <tfoot>
                      <tr className="pdf-grand-total">
                        <td colSpan={supplierPdfReviewColumns.length - 1}>
                          <label htmlFor="pdf-grand-total">Grand Total <small>(check it against the invoice)</small></label>
                        </td>
                        <td>
                          <input id="pdf-grand-total" type="number" min="0" step="any" inputMode="decimal" placeholder="0.00"
                            value={pdfInvoice.grandTotal ?? ''}
                            className={Number(pdfInvoice.grandTotal) > 0 ? '' : 'pdf-ocr-missing'}
                            onChange={(event) => updatePdfInvoice('grandTotal', event.target.value)} />
                        </td>
                      </tr>
                    </tfoot>
                  </table>
                </div>
                <datalist id="catalogue-medicine-names">{meds.map((medicine) => <option key={medicine.id} value={medicine.brandName} />)}</datalist>
                {(stockProblems.length > 0 || billProblems.length > 0) && (
                  <div className="alert err" role="alert">
                    <b>Fill these before saving:</b>
                    {pdfInvoice.lines.filter((line) => missingPdfValue(line.gstPercent)).length > 1 && (
                      <div><button type="button" className="btn sm" onClick={fillGst}>Use GST 5% for all empty rows</button></div>
                    )}
                    <ul className="import-problem-list">
                      {billProblems.map((problem) => <li key={problem}>{problem}</li>)}
                      {stockProblems.map((line) => <li key={line.row}>Row {line.row} ({line.name || 'no name'}): {line.list.join(', ')}</li>)}
                    </ul>
                  </div>
                )}
                {noExpiryLines.length > 0 && (
                  <div className="alert warn">
                    <b>No expiry: {noExpiryLines.map((line) => `row ${line.row} (${line.name || 'no name'})`).join(', ')}.</b> If the bill shows it, enter it now.
                    If not, you can save the bill. Then check the medicine pack and add the expiry with View → Edit bill, or in Generate Medical Bills when the medicine is first sold.
                  </div>
                )}
                {newMedicineCount > 0 && (
                  <p className="import-help">{newMedicineCount} new {newMedicineCount === 1 ? 'medicine' : 'medicines'} will be added as Available (OTC). For prescription medicines, change the schedule on the Medicines page before selling.</p>
                )}
                <section className="import-payment">
                  <label className="pdf-review-confirm">
                    <input type="checkbox" checked={importPayment.paid} disabled={stockImporting}
                      onChange={(event) => setImportPayment({ ...importPayment, paid: event.target.checked })} />
                    {Number(pdfInvoice.grandTotal) > 0
                      ? `Already paid: record ${money(pdfInvoice.grandTotal)} (full Grand Total)`
                      : 'Already paid: record the full Grand Total'}
                  </label>
                  {importPayment.paid ? (
                    <div className="form import-payment-fields">
                      <Field label="Payment date"><input type="date" max={localDateString(new Date())} value={importPayment.paymentDate}
                        onChange={(event) => setImportPayment({ ...importPayment, paymentDate: event.target.value })} /></Field>
                      <Field label="Method"><select value={importPayment.mode} onChange={(event) => setImportPayment({ ...importPayment, mode: event.target.value })}><option value="CASH">Cash</option><option value="UPI">UPI</option><option value="BANK_TRANSFER">Bank transfer</option><option value="CHEQUE">Cheque</option><option value="OTHER">Other</option></select></Field>
                      <Field label="Reference no."><input maxLength={100} placeholder="Auto-generated if left blank" value={importPayment.referenceNo}
                        onChange={(event) => setImportPayment({ ...importPayment, referenceNo: event.target.value })} /></Field>
                    </div>
                  ) : <p className="import-help">The bill will be saved as unpaid. Record the payment later from the list.</p>}
                </section>
                <div className="row">
                  <span className="grow" />
                  <button type="button" className="btn" aria-live="polite"
                    disabled={pdfStockImporting || stockImporting || !pdfInvoice.lines?.length || billProblems.length > 0 || stockProblems.length > 0}
                    onClick={handlePdfImportClick}>
                    {pdfStockImporting ? 'Saving...' : importPayment.paid ? 'Save bill (paid)' : 'Save bill (not paid)'}
                  </button>
                </div>
              </div>
            )}
          </form>
        </Modal>
      )}

      {open && (
        <Modal title="Manual stock entry against a supplier invoice" wide scrollable onClose={() => setOpen(false)}>
          {err && <div className="alert err">{err}</div>}
          {stockRequest && <div className="alert">
            Receiving {stockRequest.medicineName} · {stockRequest.requestedUnits} units requested. Packs defaults to the requested amount converted using the catalogue pack size; edit it to match the quantity actually received. MRP is entered per pack.
          </div>}
          <form onSubmit={submit} className="stack">
            <div className="form purchase-invoice-fields">
              <Field label="Supplier" full><select required value={h.supplierId} onChange={(e) => setH({ ...h, supplierId: e.target.value })}><option value="">Select supplier</option>{suppliers.map((s) => <option key={s.id} value={s.id}>{s.name}{s.gstin ? ` · ${s.gstin}` : ''}</option>)}</select></Field>
              <SupplierDetails supplier={selectedReceiveSupplier} className="full" />
              <Field label="Supplier invoice no."><input required value={h.supplierInvoiceNo} onChange={(e) => setH({ ...h, supplierInvoiceNo: e.target.value })} /></Field>
              <Field label="Invoice date"><input type="date" required value={h.invoiceDate} onChange={(e) => setH({ ...h, invoiceDate: e.target.value })} /></Field>
              <Field label="Due date (optional)"><input type="date" min={h.invoiceDate} value={h.dueDate} onChange={(e) => setH({ ...h, dueDate: e.target.value })} /></Field>
              <Field label="Total invoice amount (as printed on the bill)"><input type="number" min="0" step="0.01" placeholder="e.g. 4715.00" value={invoiceTotal} onChange={(e) => setInvoiceTotal(e.target.value)} /></Field>
            </div>
            <div className="mg-help">
              <strong>How to fill</strong> Copy each line from the supplier's bill, one item card per line. Fields marked <b>*</b> are required. The line total is worked out for you.
            </div>
            <div className="mg-items">
              {items.map((it, i) => {
                const isNew = it.medicineId === NEW_MED;
                const medicine = isNew ? { gstPercent: it.newMed.gstPercent, hsnCode: it.newMed.hsnCode } : meds.find((row) => row.id === it.medicineId);
                const gross = Number(it.rate || 0) * Number(it.packs || 0);
                const discount = gross * Number(it.discountPercent || 0) / 100;
                const taxable = Math.max(0, gross - discount);
                const lineTotal = taxable + taxable * Number(medicine?.gstPercent || 0) / 100;
                const nm = (patch) => setItem(i, { newMed: { ...it.newMed, ...patch } });
                return (
                  <section className="mg-card" key={i} aria-label={`Item ${i + 1}`}>
                    <header className="mg-card-head">
                      <span className="mg-badge">Item {i + 1}</span>
                      <span className="mg-line-total">Line total <b>{money(lineTotal)}</b></span>
                      {items.length > 1 && <button type="button" className="link" onClick={() => setItems((a) => a.filter((_, j) => j !== i))}>Remove item</button>}
                    </header>

                    <div className="mg-step">1. Which medicine?</div>
                    <label className="mg-f mg-wide">Medicine name *
                      <select required value={it.medicineId} onChange={(e) => setItem(i, { medicineId: e.target.value })}>
                        <option value="">Choose from your medicine list</option>
                        <option value={NEW_MED}>+ Not in my list - add as a new medicine</option>
                        {meds.map((m) => <option key={m.id} value={m.id}>{m.brandName} · {m.unitsPerPack} units/pack</option>)}
                      </select>
                      <small>Pick the medicine exactly as written on the bill.</small>
                    </label>
                    {isNew && (
                      <div className="mg-grid mg-new">
                        <label className="mg-f mg-wide">New medicine name *
                          <input required placeholder="e.g. NEOMOL IV" value={it.newMed.brandName} onChange={(e) => nm({ brandName: e.target.value })} />
                          <small>Brand name as printed on the bill.</small>
                        </label>
                        <label className="mg-f">Generic / salt name
                          <input placeholder="e.g. Paracetamol" value={it.newMed.genericName} onChange={(e) => nm({ genericName: e.target.value })} />
                          <small>Optional.</small>
                        </label>
                        <label className="mg-f">Units in one pack *
                          <input type="number" min="1" required value={it.newMed.unitsPerPack} onChange={(e) => nm({ unitsPerPack: e.target.value })} />
                          <small>Tablets in a strip, or 1 for a bottle, vial or tube.</small>
                        </label>
                        <label className="mg-f">GST % *
                          <input type="number" min="0" step="0.01" required value={it.newMed.gstPercent} onChange={(e) => nm({ gstPercent: e.target.value })} />
                          <small>Usually 5, 12 or 18 on the bill.</small>
                        </label>
                        <label className="mg-f">HSN code
                          <input placeholder="e.g. 3004" value={it.newMed.hsnCode} onChange={(e) => nm({ hsnCode: e.target.value })} />
                          <small>Optional. Printed next to the item.</small>
                        </label>
                      </div>
                    )}
                    {!isNew && medicine?.hsnCode && <p className="mg-note">HSN {medicine.hsnCode} · GST {medicine.gstPercent}%</p>}

                    <div className="mg-step">2. What did you receive?</div>
                    <div className="mg-grid">
                      <label className="mg-f">Packs received *
                        <input aria-label={`Line ${i + 1} quantity (packs)`} type="number" min="1" required value={it.packs} onChange={(e) => setItem(i, { packs: e.target.value })} />
                        <small>"Qty" on the bill.</small>
                      </label>
                      <label className="mg-f">Free packs
                        <input type="number" min="0" value={it.freePacks} onChange={(e) => setItem(i, { freePacks: e.target.value })} />
                        <small>Free / scheme packs. Put 0 if none.</small>
                      </label>
                      <label className="mg-f">Batch number *
                        <input aria-label={`Line ${i + 1} batch`} required placeholder="e.g. B2417" value={it.batchNo} onChange={(e) => setItem(i, { batchNo: e.target.value })} />
                        <small>Printed on the strip or bill.</small>
                      </label>
                      <label className="mg-f">Expiry date *
                        <input aria-label={`Line ${i + 1} expiry`} type="date" required value={it.expiryDate} onChange={(e) => setItem(i, { expiryDate: e.target.value })} />
                        <small>Pick the last day of the expiry month.</small>
                      </label>
                      <label className="mg-f">Manufacturing date
                        <input type="date" value={it.mfgDate} onChange={(e) => setItem(i, { mfgDate: e.target.value })} />
                        <small>Optional.</small>
                      </label>
                    </div>

                    <div className="mg-step">3. Prices on the bill</div>
                    <div className="mg-grid">
                      <label className="mg-f">MRP per pack (Rs) *
                        <input aria-label={`Line ${i + 1} MRP`} type="number" step="0.01" min="0" required value={it.mrp} onChange={(e) => setItem(i, { mrp: e.target.value })} />
                        <small>Maximum retail price printed on the pack.</small>
                      </label>
                      <label className="mg-f">Your buying rate per pack (Rs) *
                        <input aria-label={`Line ${i + 1} sale rate`} type="number" step="0.01" min="0" required value={it.rate} onChange={(e) => setItem(i, { rate: e.target.value })} />
                        <small>"S.Rate" column: what the supplier charges you, before GST.</small>
                      </label>
                      <label className="mg-f">Discount %
                        <input type="number" min="0" max="100" step="0.01" value={it.discountPercent} onChange={(e) => setItem(i, { discountPercent: e.target.value })} />
                        <small>Supplier discount on this line. Put 0 if none.</small>
                      </label>
                    </div>
                  </section>
                );
              })}
            </div>
            <div className="row purchase-total-preview">
              <span>Subtotal {money(manualTotals.subtotal)}</span><span>Discount {money(manualTotals.discount)}</span>
              <span>Estimated GST {money(manualTotals.tax)}</span><span>Net total {money(manualTotals.total)}</span><span>Round off {money(Math.round(manualTotals.total) - manualTotals.total)}</span><b>Grand total {money(Math.round(manualTotals.total))}</b>
              {invoiceTotal !== '' && (() => {
                const diff = Number(invoiceTotal) - Math.round(manualTotals.total);
                return Math.abs(diff) < 0.5
                  ? <span style={{ color: '#1a7f4b' }}>Matches invoice total {money(Number(invoiceTotal))}</span>
                  : <span style={{ color: '#b45309' }}>Invoice total {money(Number(invoiceTotal))} · difference {money(diff)} — check the lines</span>;
              })()}
            </div>
            <div className="row">
              <button type="button" className="btn ghost" onClick={() => setItems((a) => [...a, { ...blankItem }])}>+ Add another item</button>
              <span className="grow" />
              <button className="btn">Save and add to stock</button>
            </div>
          </form>
        </Modal>
      )}
    </>
  );
}

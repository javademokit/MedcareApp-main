import { useEffect, useRef, useState } from 'react';
import { useLocation, useNavigate } from 'react-router-dom';
import api, { errMsg } from '../api';
import { useAuth } from '../auth';
import { date, money } from '../fmt';
import { Empty, Field, MissingExpiry, Modal } from '../components/ui';
import { InvoiceColumnHeads, invoiceColumns } from '../components/invoiceColumns';
import ManualInvoice from '../components/ManualInvoice';
import { blankPdfLine, lineLooksOdd, lineStockProblems, localDateString, medicineKey, missingPdfValue, packUnits } from '../components/invoiceLines';
import EditBill, { canEditBill, needsExpiry } from '../components/EditBill';

const today = localDateString(new Date());
// The payment box of the import window is hidden for now: every imported invoice is recorded as fully paid (UPI, today).
// Set to true to show the box again.
const SHOW_IMPORT_PAYMENT = false;
// The Void button of an opened bill is hidden for now. Set to true to show it again.
const SHOW_VOID_BILL = false;
// The payment list of an opened bill is hidden for now. Set to true to show it again.
const SHOW_BILL_PAYMENTS = false;
const newImportPayment = () => ({ paid: true, paymentDate: localDateString(new Date()), mode: 'UPI', referenceNo: '' });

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
  const purchaseLoadSeq = useRef(0);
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
  const [open, setOpen] = useState(false);
  const [stockRequest, setStockRequest] = useState(null);
  const [pendingStockRequest, setPendingStockRequest] = useState(null);
  const [stockRequestStockSaved, setStockRequestStockSaved] = useState(false);
  const [stockRequestResult, setStockRequestResult] = useState(null);
  const [stockRequestUpdateError, setStockRequestUpdateError] = useState('');
  const [stockRequestUpdateBusy, setStockRequestUpdateBusy] = useState(false);
  const selectedPdfSupplier = suppliers.find((supplier) => supplier.id === (pdfPreview?.supplierId || pdfSupplierId));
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
    const sequence = ++purchaseLoadSeq.current; // a slow older answer must not replace the newest filter
    try {
      const { data } = await api.get('/purchases', { params: { ...filters, ...overrides, pageSize: filters.pageSize } });
      if (sequence !== purchaseLoadSeq.current) return;
      setList(data.purchases || []);
      setPurchasePage({
        page: data.page, pageSize: data.pageSize, total: data.total, netTotal: data.netTotal,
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
  useEffect(() => {
    const request = location.state?.stockRequest;
    if (!request) return;
    setStockRequest(request);
    setPendingStockRequest(request);
    setStockRequestStockSaved(false);
    setStockRequestResult(null);
    setStockRequestUpdateError('');
    navigate(location.pathname, { replace: true, state: null });
  }, [location.pathname, location.state, navigate]);
  useEffect(() => {
    if (!pendingStockRequest?.medicineId || !meds.length) return;
    if (meds.some((item) => item.id === pendingStockRequest.medicineId)) setOpen(true);
    else setPurchaseError(`Could not find ${pendingStockRequest.medicineName} in the active medicine catalogue.`);
    setPendingStockRequest(null);
  }, [pendingStockRequest, meds]);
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
      setPurchaseError('');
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
      if (paymentError) setStockImportError(`Invoice ${data.supplierInvoiceNo} was saved, but its payment was not recorded: ${paymentError} Do not import it again; open the bill in the list below and press Record payment.`);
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

  const closeStockImport = () => {
    if (stockImporting) return;
    if (pdfPreview?.invoice && (!pdfDraftId || pdfDraftDirty)
      && !window.confirm('Close and discard this unsaved invoice review?')) return;
    setStockImportOpen(false);
  };

  const pdfInvoice = pdfPreview?.invoice;
  const alreadyImported = /already been imported/i.test(stockImportError);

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
      value={(field === 'pack' ? line.pack ?? line.unitsPerPack : line[field]) ?? ''}
      aria-label={`Line ${index + 1} ${field}`}
      className={(missingPdfValue(line[field]) && field !== 'freeQty')
        || (['qty', 'rate', 'totalAmount'].includes(field) && lineLooksOdd(line)) ? 'pdf-ocr-missing' : ''}
      title={missingPdfValue(line[field]) ? 'Not read from the invoice. Verify or enter it from the invoice.' : undefined}
      onChange={(event) => {
        updatePdfLine(index, field, event.target.value);
        if (field === 'pack') updatePdfLine(index, 'unitsPerPack', packUnits(event.target.value) ?? '');
      }}
    />
  );

  // the invoice and its stock are saved from here on; like an imported invoice it is recorded as fully paid
  const openStockRequest = stockRequest && !stockRequestResult && !stockRequestStockSaved ? stockRequest : null;
  const manualInvoiceSaved = async (data) => {
    setOpen(false);
    setStockImportError('');
    let paidAmount = 0;
    try {
      const payment = newImportPayment();
      const amount = Math.round(Number(data.total) * 100) / 100;
      await api.post(`/purchases/${data.id}/payments`, { amount, paymentDate: payment.paymentDate, mode: payment.mode, referenceNo: '', notes: '' });
      paidAmount = amount;
    } catch (error) {
      setStockImportError(`Invoice ${data.supplierInvoiceNo} was saved, but its payment was not recorded: ${errMsg(error)} Do not enter it again.`);
    }
    setStockImportResult({ ...data, paidAmount });
    load();
    if (openStockRequest) {
      setStockRequestStockSaved(true);
      await markLinkedRequestReceived(openStockRequest, openStockRequest.medicineId);
    }
  };

  return (
    <>
      <div className="head">
        <h1>Supplier Invoice Catalog and Manually Import</h1>
        <div className="row">
          {canEdit && (
            <>
              {/* Switched off for now: remove "disabled" to use it again. */}
              <button className="btn" disabled title="Import Invoices is switched off" onClick={() => {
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
                Import Invoices
              </button>
            </>
          )}
          {canEdit && <button className="btn" onClick={() => { setStockImportError(''); setStockImportResult(null); setOpen(true); }}>Manual Invoice entry</button>}
        </div>
      </div>
      <div className="pur-filter">
        <Field label="From date"><input type="date" max={filters.to || undefined} value={filters.from}
          onChange={(e) => setFilters({ ...filters, from: e.target.value, page: 0 })} /></Field>
        <Field label="To date"><input type="date" min={filters.from || undefined} value={filters.to}
          onChange={(e) => setFilters({ ...filters, to: e.target.value, page: 0 })} /></Field>
        <Field label="Supplier name"><select value={filters.supplierId} onChange={(e) => setFilters({ ...filters, supplierId: e.target.value, page: 0 })}>
          <option value="">All suppliers</option>
          {suppliers.map((supplier) => <option key={supplier.id} value={supplier.id}>{supplier.name}</option>)}
        </select></Field>
        <div className="pur-filter-total" aria-live="polite">
          <small>Total amount purchased</small>
          <b>{purchasePage.netTotal != null ? money(purchasePage.netTotal) : '—'}</b>
        </div>
        {(filters.from || filters.to || filters.supplierId) && (
          <button type="button" className="link pur-filter-clear" onClick={() => setFilters({ ...filters, from: '', to: '', supplierId: '', page: 0 })}>Clear filters</button>
        )}
        {filters.from && filters.to && filters.from > filters.to && <p className="pur-filter-error" role="alert">From date is after To date. Please correct the dates.</p>}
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
              <p>Enter the supplier invoice with this medicine. Saving creates the branch stock batch used for invoice generation and then sends the availability SMS.</p>
              <button className="btn sm" onClick={() => { setStockImportError(''); setStockImportResult(null); setOpen(true); }}>Enter received stock</button>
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
      {supplierError && <div className="alert err" role="alert">{supplierError} <button className="link" onClick={() => navigate('/suppliers')}>Open suppliers</button></div>}
      {stockImportError && !stockImportOpen && <div className="alert err" role="alert">{stockImportError}</div>}
      {stockImportResult && (
        <div className={`alert ${stockImportResult.stockReceived === false || stockImportResult.stockReceiveWarning ? 'warn' : 'ok'}`} role="status">
          <b>{stockImportResult.stockReceived === false ? 'Invoice saved to the database.' : `Invoice ${stockImportResult.supplierInvoiceNo} received from ${stockImportResult.supplierName}.`}</b>
          {stockImportResult.stockReceiveWarning && <div>{stockImportResult.stockReceiveWarning}</div>}
          <div>{stockImportResult.stockReceived === false
            ? (stockImportResult.paidAmount > 0
              ? `${money(stockImportResult.paidAmount)} recorded as paid. No stock was added.`
              : 'No stock was added. The bill is unpaid; when you pay it, open the bill in the list below and press Record payment.')
            : `${stockImportResult.items?.length || 0} line items · Total ${money(stockImportResult.total)}. Stock is now in the medicine catalogue and POS.${stockImportResult.paidAmount > 0 ? ` ${money(stockImportResult.paidAmount)} recorded as paid.` : ''}`}</div>
          <button className="link" onClick={() => navigate(`/suppliers?supplierId=${encodeURIComponent(stockImportResult.supplierId)}`)}>View this supplier's invoices</button>
        </div>
      )}
      {purchaseError && !detail && <div className="alert err" role="alert">{purchaseError}</div>}
      <section className="panel">
        <div className="scroll">
          <table className="tbl pur-list">
            <thead><tr><th>Invoice date</th><th>Invoice uploaded date</th><th>Supplier</th><th>Invoice no.</th><th className="num">Items</th><th className="num">Net amount</th><th>Source</th><th>Entered by</th></tr></thead>
            <tbody>
              {list.map((g) => (
                <tr key={g.id} className={g.status === 'VOIDED' ? 'pur-voided' : ''} title="Click to see the full bill" onClick={() => openPurchase(g.id)}>
                  <td>{date(g.invoiceDate || g.receivedDate || g.createdAt)}</td>
                  <td>{date(g.receivedDate || g.createdAt)}</td>
                  <td className="pur-supplier">{g.supplierName}</td>
                  <td><button type="button" className="pur-inv pur-open" onClick={(event) => { event.stopPropagation(); openPurchase(g.id); }}>{g.supplierInvoiceNo}</button></td>
                  <td className="num">{g.items?.length || 0}</td>
                  <td className="num">{money(g.total)}</td>
                  <td>
                    <span className="pur-source">
                      {g.source === 'EXCEL_IMPORT' ? 'Excel' : g.source === 'PDF_IMPORT' ? 'PDF' : 'Manual'}
                      {g.stockReceived === false && g.status !== 'VOIDED' && <span className="badge OPEN" title="Saved before stock was added automatically.">No stock added</span>}
                      {needsExpiry(g) && <span className="badge OPEN" title="Open the bill and press Edit bill to add the expiry.">Add expiry</span>}
                      {g.status === 'VOIDED' && <span className="badge RECALLED">Voided</span>}
                    </span>
                  </td>
                  <td>{g.createdBy}</td>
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
        <Modal title={`Invoice number ${detail.purchase.supplierInvoiceNo}`} wide scrollable onClose={() => setDetail(null)}>
          {editingBill && (
            <EditBill purchase={detail.purchase} suppliers={suppliers} onCancel={() => setEditingBill(false)}
              onSaved={async () => { await openPurchase(detail.purchase.id); await loadPurchases(); }} />
          )}
          {!editingBill && <>
          {purchaseError && !paymentTarget && <div className="alert err" role="alert">{purchaseError}</div>}
          <div className="pur-actions">
            {hasRole('ADMIN', 'MANAGER') && canEditBill(detail.purchase) && (
              <button type="button" className="btn" onClick={() => setEditingBill(true)}>Edit bill</button>
            )}
            {canEdit && detail.purchase.status === 'ACTIVE' && Number(detail.purchase.amountPaid || 0) < Number(detail.purchase.total || 0) && (
              <button type="button" className="btn" onClick={() => {
                const bill = detail.purchase;
                setPurchaseError('');
                setPaymentTarget(bill);
                setPaymentForm({ amount: (Number(bill.total || 0) - Number(bill.amountPaid || 0)).toFixed(2), paymentDate: today, mode: 'UPI', referenceNo: '', notes: '' });
              }}>Record payment</button>
            )}
            {SHOW_VOID_BILL && isAdmin && detail.purchase.status === 'ACTIVE' && (
              <button type="button" className="btn ghost pur-void" onClick={() => voidPurchase(detail.purchase)}>Void bill</button>
            )}
          </div>
          <div className="purchase-detail-summary">
            {needsExpiry(detail.purchase) && <div className="alert warn">Some medicines have no expiry, because it was not on the bill. Check the medicine pack, press Edit bill and add it. It can also be added in Generate Medical Bills, when the medicine is first sold.</div>}
            {detail.purchase.stockReceived === false && detail.purchase.status !== 'VOIDED' && <div className="alert warn">This bill was saved without stock.</div>}
            {detail.purchase.stockReceiveWarning && detail.purchase.status !== 'VOIDED' && detail.purchase.stockReceived !== false && <div className="alert warn">{detail.purchase.stockReceiveWarning}</div>}
            <p><b>{detail.purchase.supplierName}</b> · Invoice date {date(detail.purchase.invoiceDate)} · Invoice uploaded date {date(detail.purchase.receivedDate)}</p>
            <p>Supplier GSTIN {detail.purchase.supplierGstin || '—'} · Supplier phone {detail.purchase.supplierPhone || '—'} · Licence {detail.purchase.supplierDrugLicenceNo || '—'}</p>
            <p>Total <b>{money(detail.purchase.total)}</b></p>
             {detail.purchase.invoiceDocumentId && (
               <button type="button" className="btn ghost" onClick={() => downloadInvoicePdf(detail.purchase)}>
                 Download original invoice PDF
               </button>
             )}
             {invoicePdfError && <div className="alert err" role="alert">{invoicePdfError}</div>}
          </div>
          <div className="pdf-import-table-scroll">
            <table className="tbl pdf-import-table pdf-view-table">
              <InvoiceColumnHeads />
              <tbody>{detail.purchase.items?.map((item, index) => {
                const units = Number(item.qty || 0) + Number(item.freeQty || 0);
                const amount = (value) => (value != null ? money(value) : '—');
                const cells = {
                  itemName: <>{item.medicineName || item.supplierItemName || '—'}{detail.purchase.stockReceived !== false && <small className="pdf-stock-note">{units} {units === 1 ? 'unit' : 'units'} added to stock</small>}</>,
                  qty: item.packs || item.qty || 0,
                  freeQty: item.freePacks || item.freeQty || 0,
                  pack: item.pack || '—',
                  batchNo: item.batchNo || '—',
                  hsnCode: item.hsnCode || '—',
                  expiryDate: item.expiryDate ? date(item.expiryDate) : <MissingExpiry />,
                  mrp: amount(item.mrp),
                  rate: amount(item.rate ?? item.saleRate),
                  gstPercent: item.gstPercent != null ? item.gstPercent : '—',
                  totalAmount: amount(item.lineTotal),
                };
                return (
                  <tr key={`${item.batchNo}-${index}`}>
                    {invoiceColumns.map((column) => <td key={column.field} data-label={column.label} className={column.className || ''}>{cells[column.field]}</td>)}
                  </tr>
                );
              })}</tbody>
            </table>
          </div>
          {SHOW_BILL_PAYMENTS && <>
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

      {/* shown over the import window, because its top may be scrolled out of view */}
      {stockImportOpen && stockImportError && (
        <div className="import-error-popup">
          <Modal centered title={alreadyImported ? 'Bill already imported' : 'Please check'} onClose={() => setStockImportError('')}>
            <div className="import-error-body" role="alert"
              onKeyDown={(event) => { if (event.key === 'Escape') { event.stopPropagation(); setStockImportError(''); } }}>
              <span className="import-error-icon" aria-hidden="true">!</span>
              <p><b>{stockImportError}</b></p>
              {alreadyImported && <p>Bill {pdfInvoice?.invoiceNo || ''} from {selectedPdfSupplier?.name || 'this supplier'} is already saved. Nothing was added again.</p>}
              <button type="button" className="btn" autoFocus onClick={() => setStockImportError('')}>OK</button>
            </div>
          </Modal>
        </div>
      )}

      {stockImportOpen && (
        <Modal title="Import Supplier Invoices" wide scrollable hideClose onClose={closeStockImport}>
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
                  <p>Pack is shown as printed on the bill, such as 10, 15'S, 100ML or VIAL.</p>
                </div>
                <div className="pdf-import-table-scroll">
                  <table className="tbl pdf-import-table">
                    <InvoiceColumnHeads />
                    <tbody>
                      {pdfInvoice.lines.map((line, index) => (
                        <tr key={index} className={rowsToCheck.includes(index + 1) ? 'pdf-row-check' : ''}>
                          {invoiceColumns.map((column) => (
                            <td key={column.field} data-label={column.label} className={column.className || ''}>
                              {updatePdfLineField(index, line, column.field, column.type)}
                              {column.field === 'pack' && !(packUnits(line.pack ?? line.unitsPerPack) >= 1 && packUnits(line.pack ?? line.unitsPerPack) === Number(line.unitsPerPack)) && (
                                <label className="pdf-pack-units">Pieces in 1 pack
                                  <input type="number" min="1" step="1" value={line.unitsPerPack ?? ''} className={Number(line.unitsPerPack) >= 1 ? '' : 'pdf-ocr-missing'}
                                    onChange={(event) => updatePdfLine(index, 'unitsPerPack', event.target.value)} />
                                </label>
                              )}
                              {column.field === 'expiryDate' && !line.expiryDate && <small className="pdf-stock-note">Not on bill</small>}
                              {column.field === 'itemName' && line.itemName?.length > 36 && <small className="pdf-full-name">{line.itemName}</small>}
                              {column.field === 'itemName' && <small className="pdf-stock-note">{stockNote(line)}</small>}
                            </td>
                          ))}
                        </tr>
                      ))}
                    </tbody>
                    <tfoot>
                      <tr className="pdf-grand-total">
                        <td colSpan={invoiceColumns.length - 1}>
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
                {SHOW_IMPORT_PAYMENT && <section className="import-payment">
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
                </section>}
              </div>
            )}
            <div className="row import-actions">
              <button type="button" className="btn ghost" disabled={stockImporting} onClick={closeStockImport}>Close</button>
              {pdfInvoice && (
                <button type="button" className="btn" aria-live="polite"
                  disabled={pdfStockImporting || stockImporting || !pdfInvoice.lines?.length || billProblems.length > 0 || stockProblems.length > 0}
                  onClick={handlePdfImportClick}>
                  {pdfStockImporting ? 'Saving...' : 'Save Invoice'}
                </button>
              )}
            </div>
          </form>
        </Modal>
      )}

      {open && (
        <ManualInvoice suppliers={suppliers} meds={meds} stockRequest={openStockRequest}
          onClose={() => setOpen(false)} onSaved={manualInvoiceSaved} />
      )}
    </>
  );
}

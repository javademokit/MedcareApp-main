import { useEffect, useRef, useState } from 'react';
import { useLocation, useNavigate } from 'react-router-dom';
import api, { errMsg } from '../api';
import { useAuth } from '../auth';
import { date, money } from '../fmt';
import { Empty, Field, Modal } from '../components/ui';

const NEW_MED = '__new__';
const blankNewMed = { brandName: '', genericName: '', manufacturer: '', dosageForm: 'Tablet', unitsPerPack: 10, hsnCode: '', gstPercent: 12, schedule: 'OTC' };
const blankItem = { medicineId: '', newMed: blankNewMed, batchNo: '', mfgDate: '', expiryDate: '', packs: 1, freePacks: 0, rate: '', mrp: '', discountPercent: 0 };
const blankPdfLine = {
  itemName: '', qty: '', batchNo: '', expiryDate: '', mrp: '', rate: '', hsnCode: '', totalAmount: '',
};
const supplierPdfReviewColumns = [
  { field: 'itemName', label: 'Item description / Item name', type: 'text', className: 'pdf-item-name-cell' },
  { field: 'qty', label: 'Qty', type: 'number', className: 'num' },
  { field: 'batchNo', label: 'Batch', type: 'text' },
  { field: 'expiryDate', label: 'Expiry', type: 'date' },
  { field: 'mrp', label: 'MRP', type: 'number', className: 'num' },
  { field: 'rate', label: 'S.Rate', type: 'number', className: 'num' },
  { field: 'hsnCode', label: 'HSN code', type: 'text' },
  { field: 'totalAmount', label: 'Total Amount', type: 'number', className: 'num' },
];
const localDateString = (value) => `${value.getFullYear()}-${String(value.getMonth() + 1).padStart(2, '0')}-${String(value.getDate()).padStart(2, '0')}`;
const today = localDateString(new Date());
const missingPdfValue = (value) => value === null || value === undefined || value === '';
const hasMissingPdfLineValues = (line) => supplierPdfReviewColumns
  .some((column) => missingPdfValue(line[column.field]));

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
  const [stockReceivingId, setStockReceivingId] = useState(null);
  const [invoicePdfError, setInvoicePdfError] = useState('');
  const [filters, setFilters] = useState({ from: '', to: '', supplierId: '', status: '', source: '', q: '', page: 0, pageSize: 25 });
  const [detail, setDetail] = useState(null);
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
  const [stockFile, setStockFile] = useState(null);
  const [stockImportPreview, setStockImportPreview] = useState(null);
  const [stockImportSupplierId, setStockImportSupplierId] = useState('');
  const [stockImportMode, setStockImportMode] = useState('EXCEL');
  const [stockQuantityUnit, setStockQuantityUnit] = useState('BASE_UNIT');
  const [pdfFile, setPdfFile] = useState(null);
  const [pdfPreview, setPdfPreview] = useState(null);
  const [pdfSupplierId, setPdfSupplierId] = useState('');
  const [pdfUseAi, setPdfUseAi] = useState(false);
  const [pdfDrafts, setPdfDrafts] = useState([]);
  const [pdfDraftsLoading, setPdfDraftsLoading] = useState(false);
  const [pdfDraftId, setPdfDraftId] = useState(null);
  const [pdfDraftSaving, setPdfDraftSaving] = useState(false);
  const [pdfStockImporting, setPdfStockImporting] = useState(false);
  const [pdfDraftProgress, setPdfDraftProgress] = useState(0);
  const [pdfDraftFileName, setPdfDraftFileName] = useState('');
  const [pdfDraftDirty, setPdfDraftDirty] = useState(false);
  const [pdfDraftMessage, setPdfDraftMessage] = useState('');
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
  useEffect(() => {
    loadPurchaseReports(reportSupplierId);
    loadSupplierRevenue(revenuePeriod, reportSupplierId);
  }, [reportSupplierId]);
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
  const receivePurchaseStock = async (purchase) => {
    setPurchaseError('');
    setStockReceivingId(purchase.id);
    try {
      const { data } = await api.post(`/purchases/${purchase.id}/receive-stock`);
      setStockImportResult(data);
      await Promise.all([
        loadPurchases(),
        api.get('/medicines', { params: { limit: 500 } }).then((response) => setMeds(response.data)),
      ]);
      if (detail?.purchase?.id === purchase.id) await openPurchase(purchase.id);
    } catch (error) {
      setPurchaseError(errMsg(error));
    } finally {
      setStockReceivingId(null);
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

  const downloadStockTemplate = async () => {
    setStockImportError('');
    try {
      const { data } = await api.get('/purchases/import-template', { responseType: 'blob' });
      const url = URL.createObjectURL(data);
      const link = document.createElement('a');
      link.href = url;
      link.download = 'stock-import-template.xlsx';
      document.body.appendChild(link);
      link.click();
      link.remove();
      window.setTimeout(() => URL.revokeObjectURL(url), 1000);
    } catch (e) {
      setStockImportError(errMsg(e));
    }
  };

  const previewStockExcel = async (file, supplierId = stockImportSupplierId) => {
    if (!file || !supplierId) return;
    setStockImportError('');
    setStockImportPreview(null);
    setStockImporting(true);
    const formData = new FormData();
    formData.append('file', file);
    formData.append('supplierId', supplierId);
    try {
      const { data } = await api.post('/purchases/import/preview', formData);
      setStockImportPreview(data);
      setStockQuantityUnit(data.quantityUnit || 'BASE_UNIT');
    } catch (e) {
      setStockImportError(errMsg(e));
    } finally {
      setStockImporting(false);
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
    formData.append('useAi', String(pdfUseAi));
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

  const savePdfDraft = async () => {
    if (!pdfPreview?.invoice || !pdfSupplierId || (!pdfDraftId && !pdfFile)) return;
    setStockImportError('');
    setPdfDraftMessage('');
    setStockImporting(true);
    setPdfDraftSaving(true);
    setPdfDraftProgress(0);
    const onUploadProgress = ({ loaded, total }) => {
      if (total) setPdfDraftProgress(Math.min(96, Math.round((loaded / total) * 96)));
    };
    try {
      let savedDraft;
      if (pdfDraftId) {
        ({ data: savedDraft } = await api.put(
          `/purchases/import/pdf/drafts/${pdfDraftId}`, pdfPreview.invoice, { onUploadProgress }));
      } else {
        const formData = new FormData();
        formData.append('supplierId', pdfSupplierId);
        formData.append('invoice', new Blob([JSON.stringify(pdfPreview.invoice)], { type: 'application/json' }));
        formData.append('file', pdfFile);
        ({ data: savedDraft } = await api.post('/purchases/import/pdf/drafts', formData, { onUploadProgress }));
      }
      setPdfDraftProgress(100);
      const savedSummary = {
        id: savedDraft.id,
        supplierId: savedDraft.supplierId,
        supplierName: savedDraft.preview?.supplierName,
        invoiceNo: savedDraft.preview?.invoice?.invoiceNo,
        invoiceDate: savedDraft.preview?.invoice?.invoiceDate,
        updatedAt: savedDraft.updatedAt,
        lineCount: savedDraft.preview?.invoice?.lines?.length || 0,
      };
      setPdfDrafts((current) => [savedSummary, ...current.filter((draft) => draft.id !== savedSummary.id)]
        .sort((left, right) => new Date(right.updatedAt || 0) - new Date(left.updatedAt || 0)));
      setPdfFile(null);
      setPdfDraftId(null);
      setPdfDraftFileName('');
      setPdfDraftDirty(false);
      setPdfPreview(null);
      setPdfDraftMessage('Draft saved to the database. No stock has been added. Select it from the list to continue editing.');
      void loadPdfDrafts();
    } catch (error) {
      setStockImportError(errMsg(error));
    } finally {
      setPdfDraftSaving(false);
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
    if (!pdfPreview?.invoice || (!pdfFile && !pdfDraftId) || pdfDraftDirty) return;
    setStockImportError('');
    setStockImportResult(null);
    setStockImporting(true);
    setPdfStockImporting(true);
    try {
      let data;
      if (pdfDraftId) {
        ({ data } = await api.post(`/purchases/import/pdf/drafts/${pdfDraftId}/import`));
      } else {
        const formData = new FormData();
        formData.append('supplierId', pdfSupplierId);
        formData.append('invoice', new Blob([JSON.stringify(pdfPreview.invoice)], { type: 'application/json' }));
        formData.append('file', pdfFile);
        ({ data } = await api.post('/purchases/import/pdf', formData));
      }
      setStockImportOpen(false);
      setPdfFile(null);
      setPdfPreview(null);
      setPdfDraftId(null);
      setPdfDraftFileName('');
      setPdfDraftDirty(false);
      setPdfDraftMessage('');
      setStockImportResult(data);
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

  const canCommitStockImport = Boolean(stockImportPreview && stockFile
    && stockImportPreview.supplierId === stockImportSupplierId)
    && !stockImportPreview.duplicateInvoice
    && (canAddMedicine || stockImportPreview.unmatchedMedicines.length === 0);
  const pdfInvoice = pdfPreview?.invoice;

  const handlePdfImportClick = () => {
    setStockImportError('');
    importReviewedPdf();
  };

  const updatePdfLineField = (index, line, field, type = 'text') => (
    <input
      type={type}
      step={type === 'number' ? 'any' : undefined}
      value={line[field] ?? ''}
      aria-label={`Line ${index + 1} ${field}`}
      className={missingPdfValue(line[field]) ? 'pdf-ocr-missing' : ''}
      title={missingPdfValue(line[field]) ? 'Not read from the PDF. Verify or enter it from the invoice.' : undefined}
      onChange={(event) => updatePdfLine(index, field, event.target.value)}
    />
  );

  const commitStockImport = async () => {
    setStockImportError('');
    setStockImportResult(null);
    setStockImporting(true);
    const formData = new FormData();
    formData.append('supplierId', stockImportSupplierId);
    formData.append('quantityUnit', stockQuantityUnit);
    formData.append('file', stockFile);
    try {
      const { data } = await api.post('/purchases/import', formData);
      setStockImportOpen(false);
      setStockFile(null);
      setStockImportResult({
        ...data,
        importedNewMedicines: stockImportPreview?.unmatchedMedicines.map((item) => item.name) || [],
      });
      setStockImportPreview(null);
      try {
        const [purchasesResponse, medicinesResponse] = await Promise.all([
          api.get('/purchases', { params: filters }),
          api.get('/medicines', { params: { limit: 500 } }),
        ]);
        setList(purchasesResponse.data.purchases || []);
        setPurchasePage(purchasesResponse.data);
        setMeds(medicinesResponse.data);
      } catch (e) {
        setStockImportError(`Stock was received, but the page could not refresh: ${errMsg(e)}`);
      }
    } catch (e) {
      setStockImportError(errMsg(e));
    } finally {
      setStockImporting(false);
    }
  };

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
        <h1>Supplier invoices</h1>
        <div className="row">
          {canEdit && (
            <>
              <button className="btn" onClick={() => {
                setStockImportError('');
                setStockImportResult(null);
                setStockFile(null);
                setStockImportPreview(null);
                setStockImportSupplierId('');
                setStockImportMode('EXCEL');
                setPdfFile(null);
                setPdfPreview(null);
                setPdfSupplierId('');
                setPdfDraftId(null);
                setPdfDraftFileName('');
                setPdfDraftDirty(false);
                setPdfDraftMessage('');
                setStockImportOpen(true);
                loadPdfDrafts();
              }}>
                Import stock
              </button>
            </>
          )}
          {canEdit && <button className="btn" onClick={() => { setErr(''); setOpen(true); }}>Manual stock entry</button>}
          {canAddMedicine && <button className="btn ghost" onClick={() => navigate('/medicines')}>Manage medicines</button>}
          {canEdit && <details className="more-actions">
            <summary className="btn ghost">More</summary>
            <div className="more-actions-menu">
              <button className="link" onClick={downloadStockTemplate}>Download stock template</button>
              <button className="link" onClick={() => navigate('/suppliers')}>Manage suppliers</button>
            </div>
          </details>}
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
      <div className="import-help">Record what you buy from suppliers: import an Excel sheet or a scanned bill, or type the stock in yourself. Check every line before it is added to stock.</div>
      {supplierError && <div className="alert err" role="alert">{supplierError} <button className="link" onClick={() => navigate('/suppliers')}>Open suppliers</button></div>}
      {stockImportError && !stockImportOpen && <div className="alert err" role="alert">{stockImportError}</div>}
      {stockImportResult && (
        <div className={`alert ${stockImportResult.stockReceived === false || stockImportResult.stockReceiveWarning ? 'warn' : 'ok'}`} role="status">
          <b>{stockImportResult.stockReceived === false ? 'Invoice saved to the database.' : `Invoice ${stockImportResult.supplierInvoiceNo} received from ${stockImportResult.supplierName}.`}</b>
          {stockImportResult.stockReceiveWarning && <div>{stockImportResult.stockReceiveWarning}</div>}
          <div>{stockImportResult.stockReceived === false
            ? 'No stock was added. You can record the supplier payment now.'
            : `${stockImportResult.items?.length || 0} line items · Total ${money(stockImportResult.total)}. Stock is now available to inventory and POS.`}</div>
          {stockImportResult.importedNewMedicines?.length > 0 && (
            <div>Created {stockImportResult.importedNewMedicines.length} new medicine records: {stockImportResult.importedNewMedicines.join(', ')}.</div>
          )}
          <button className="link" onClick={() => navigate(`/suppliers?supplierId=${encodeURIComponent(stockImportResult.supplierId)}`)}>View this supplier's invoices</button>
        </div>
      )}
      {purchaseError && <div className="alert err" role="alert">{purchaseError}</div>}
      <section className="panel">
        <p className="import-help">Every supplier bill with what you owe, what you have paid and the balance left.</p>
        <form className="row purchase-filters" onSubmit={(event) => {
          event.preventDefault();
          setFilters((current) => ({ ...current, page: 0 }));
          loadPurchases();
        }}>
          <label className="f">Date range<select defaultValue="" onChange={(e) => applyDatePreset(e.target.value)}><option value="">Custom</option><option value="today">Today</option><option value="thisWeek">This week</option><option value="thisMonth">This month</option><option value="lastMonth">Last month</option></select></label>
          <label className="f">From<input type="date" value={filters.from} onChange={(e) => setFilters({ ...filters, from: e.target.value, page: 0 })} /></label>
          <label className="f">To<input type="date" value={filters.to} onChange={(e) => setFilters({ ...filters, to: e.target.value, page: 0 })} /></label>
          <label className="f">Supplier<select value={filters.supplierId} onChange={(e) => setFilters({ ...filters, supplierId: e.target.value, page: 0 })}><option value="">All suppliers</option>{suppliers.map((s) => <option key={s.id} value={s.id}>{s.name}</option>)}</select></label>
          <label className="f">Payment status<select value={filters.status} onChange={(e) => setFilters({ ...filters, status: e.target.value, page: 0 })}><option value="">All</option><option value="UNPAID">Unpaid</option><option value="PARTIAL">Partial</option><option value="PAID">Paid</option><option value="VOIDED">Voided</option></select></label>
          <label className="f">Source<select value={filters.source} onChange={(e) => setFilters({ ...filters, source: e.target.value, page: 0 })}><option value="">All sources</option><option value="MANUAL">Manual</option><option value="EXCEL_IMPORT">Excel import</option><option value="PDF_IMPORT">PDF import</option></select></label>
          <label className="f">Invoice search<input value={filters.q} onChange={(e) => setFilters({ ...filters, q: e.target.value, page: 0 })} placeholder="Invoice number" /></label>
          <label className="f">Sort by<select value={filters.sort || 'invoiceDate'} onChange={(e) => setFilters({ ...filters, sort: e.target.value })}><option value="invoiceDate">Invoice date</option><option value="receivedDate">Received date</option><option value="supplierName">Supplier</option><option value="supplierInvoiceNo">Invoice no.</option><option value="total">Net amount</option><option value="amountPaid">Paid</option></select></label>
          <label className="f">Order<select value={filters.direction || 'desc'} onChange={(e) => setFilters({ ...filters, direction: e.target.value })}><option value="desc">Newest first</option><option value="asc">Oldest first</option></select></label>
          <button type="button" className="btn ghost sm" onClick={() => setFilters({ from: '', to: '', supplierId: '', status: '', source: '', q: '', page: 0, pageSize: 25 })}>Clear filters</button>
        </form>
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
                  <td>{g.source === 'EXCEL_IMPORT' ? 'Excel' : g.source === 'PDF_IMPORT' ? 'PDF' : 'Manual'}{g.stockReceived === false && <span className="badge OPEN">Stock not received</span>}{g.status === 'VOIDED' && <span className="badge RECALLED">Voided</span>}</td><td>{g.createdBy}</td>
                  <td className="row"><button className="link" onClick={() => openPurchase(g.id)}>View</button>
                    {canEdit && g.stockReceived === false && <button className="link" disabled={stockReceivingId === g.id}
                      onClick={() => receivePurchaseStock(g)}>{stockReceivingId === g.id ? 'Receiving stock...' : 'Receive stock'}</button>}
                    {canEdit && g.status === 'ACTIVE' && Number(g.amountPaid || 0) < Number(g.total || 0) && <button className="link" onClick={() => { setPaymentTarget(g); setPaymentForm({ amount: '', paymentDate: today, mode: 'UPI', referenceNo: '', notes: '' }); }}>Payment</button>}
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

      <section className="panel purchase-reports">
        <div className="head">
          <div><h2>Purchase reports</h2><small>Daily, monthly and vendor-wise · last 30 days</small></div>
          <div className="row">
            <label className="f">Report supplier<select value={reportSupplierId} onChange={(event) => setReportSupplierId(event.target.value)}>
              <option value="">All suppliers</option>{suppliers.map((supplier) => <option key={supplier.id} value={supplier.id}>{supplier.name}</option>)}
            </select></label>
            <button className="btn ghost sm" onClick={() => { loadPurchaseReports(); loadSupplierRevenue(); }}>Refresh reports</button>
          </div>
        </div>
        {reportError && <div className="alert err">{reportError}</div>}
        {purchaseReports && <>
          <div className="ledger purchase-ledger">
            <div><span>Today</span><b>{money(purchaseReports.summary.today)}</b></div>
            <div><span>This month</span><b>{money(purchaseReports.summary.month)}</b></div>
            <div><span>Outstanding</span><b>{money(purchaseReports.summary.outstanding)}</b></div>
            <div><span>Overdue invoices</span><b>{purchaseReports.summary.overdueInvoices}</b></div>
          </div>
          <div className="grid2 report-grid">
            <div className="scroll">
              <h3>Daily purchases</h3>
              <table className="tbl"><thead><tr><th>Date</th><th>Invoices</th><th className="num">Taxable</th><th className="num">GST</th><th className="num">Net</th></tr></thead>
                <tbody>{purchaseReports.daily.map((row) => <tr key={row.date}><td>{date(row.date)}</td><td>{row.invoices}</td><td className="num">{money(row.taxable)}</td><td className="num">{money(row.gst)}</td><td className="num">{money(row.net)}</td></tr>)}</tbody>
              </table>
            </div>
            <div className="pur-pie">
              <h3>Purchases by supplier</h3>
              {(() => {
                const palette = ['#0f8a66', '#f4a62a', '#3b82c4', '#c4503a', '#7b5ea7', '#2aa6a6', '#8a9a5b', '#d97aa0'];
                const rows = (purchaseReports.vendors || []).filter((v) => Number(v.purchased) > 0)
                  .sort((a, b) => Number(b.purchased) - Number(a.purchased));
                const total = rows.reduce((sum, v) => sum + Number(v.purchased), 0);
                if (!total) return <Empty>No purchases in the last 30 days.</Empty>;
                const R = 70; const C = 2 * Math.PI * R; let offset = 0;
                return (
                  <div className="pur-pie-body">
                    <svg viewBox="0 0 200 200" role="img" aria-label="Share of purchases by supplier">
                      <g transform="rotate(-90 100 100)">
                        {rows.map((v, i) => {
                          const len = (Number(v.purchased) / total) * C;
                          const el = <circle key={v.supplierId} cx="100" cy="100" r={R} fill="none" stroke={palette[i % palette.length]} strokeWidth="34"
                            strokeDasharray={`${len} ${C - len}`} strokeDashoffset={-offset}><title>{v.supplierName}: {money(v.purchased)}</title></circle>;
                          offset += len;
                          return el;
                        })}
                      </g>
                      <text x="100" y="95" textAnchor="middle" className="pur-pie-label">Total</text>
                      <text x="100" y="117" textAnchor="middle" className="pur-pie-total">{money(total)}</text>
                    </svg>
                    <ul className="pur-pie-legend">
                      {rows.map((v, i) => (
                        <li key={v.supplierId}>
                          <i style={{ background: palette[i % palette.length] }} />
                          <span>{v.supplierName}</span>
                          <b>{money(v.purchased)}</b>
                          <small>{((Number(v.purchased) / total) * 100).toFixed(1)}%</small>
                        </li>
                      ))}
                    </ul>
                  </div>
                );
              })()}
            </div>
          </div>
          <div className="scroll">
            <h3>Monthly purchases</h3>
            <table className="tbl"><thead><tr><th>Month</th><th className="num">Invoices</th><th className="num">Net</th></tr></thead>
              <tbody>{purchaseReports.monthly.map((row) => <tr key={row.month}><td>{row.month}</td><td className="num">{row.invoices}</td><td className="num">{money(row.net)}</td></tr>)}</tbody>
            </table>
          </div>
        </>}
        {!purchaseReports && !reportError && <Empty>Select Load reports to view purchase totals and supplier balances.</Empty>}
      </section>

      <section className="panel purchase-reports">
        <div className="head">
          <div>
            <h2>Supplier-wise sales and purchases</h2>
            <small>Compare supplier purchases against sales from their batches by month or year.</small>
          </div>
          <form className="row" onSubmit={(event) => { event.preventDefault(); loadSupplierRevenue(); }}>
            <label className="f">Period<select value={revenuePeriod.interval} onChange={(e) => setRevenuePeriod({ ...revenuePeriod, interval: e.target.value })}><option value="MONTHLY">Monthly</option><option value="YEARLY">Yearly</option></select></label>
            <label className="f">Year<input type="number" min="2000" max={new Date().getFullYear() + 1} value={revenuePeriod.year} onChange={(e) => setRevenuePeriod({ ...revenuePeriod, year: e.target.value })} /></label>
            {revenuePeriod.interval === 'MONTHLY' && <label className="f">Month<select value={revenuePeriod.month} onChange={(e) => setRevenuePeriod({ ...revenuePeriod, month: Number(e.target.value) })}>
              {Array.from({ length: 12 }, (_, index) => <option key={index + 1} value={index + 1}>{new Date(2000, index, 1).toLocaleString('en-IN', { month: 'long' })}</option>)}
            </select></label>}
            <button className="btn ghost sm">Run report</button>
          </form>
        </div>
        {supplierRevenueError && <div className="alert err">{supplierRevenueError}</div>}
        <div className="scroll">
          <table className="tbl">
            <thead><tr><th>Supplier</th><th className="num">Purchase invoices</th><th className="num">Purchased</th><th className="num">Paid</th><th className="num">Purchase due</th><th className="num">Sales bills</th><th className="num">Units sold</th><th className="num">Sales revenue*</th><th className="num">Sales less purchases**</th></tr></thead>
            <tbody>{supplierRevenue.map((row) => <tr key={row.supplierId}>
              <td>{row.supplierName}</td><td className="num">{row.purchaseInvoices}</td><td className="num">{money(row.purchased)}</td>
              <td className="num">{money(row.paid)}</td><td className="num">{money(row.purchaseOutstanding)}</td>
              <td className="num">{row.salesBills}</td><td className="num">{row.unitsSold}</td>
              <td className="num">{money(row.salesRevenue)}</td><td className="num">{money(row.salesLessPurchases)}</td>
            </tr>)}</tbody>
          </table>
          {!supplierRevenueError && !supplierRevenue.length && <Empty>No supplier activity for this period.</Empty>}
        </div>
        <p className="report-footnote">* Sales revenue is billed sales including GST. Sales are attributed to the supplier recorded on the sold batch. ** Sales less purchases is a period comparison, not accounting profit; inventory timing and operating costs are not included.</p>
      </section>

      {detail?.purchase && (
        <Modal title={`Purchase ${detail.purchase.supplierInvoiceNo}`} wide scrollable onClose={() => setDetail(null)}>
          <div className="purchase-detail-summary">
            {detail.purchase.stockReceived === false && <div className="alert warn">This invoice is saved in the database, but stock has not been added. Supplier payments can still be recorded.</div>}
            {detail.purchase.stockReceiveWarning && <div className="alert warn">{detail.purchase.stockReceiveWarning}</div>}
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
            <table className="tbl"><thead><tr><th>Medicine</th><th>Pack</th><th>Batch</th><th>Expiry</th><th className="num">Invoice Qty + free</th><th className="num">Stock units</th><th className="num">S.Rate</th><th className="num">Effective cost / pack</th><th className="num">Old MRP</th><th className="num">New MRP</th><th className="num">GST</th><th className="num">Line total</th></tr></thead>
              <tbody>{detail.purchase.items?.map((item, index) => <tr key={`${item.batchNo}-${index}`}><td>{item.medicineName || item.supplierItemName || '—'}</td><td>{item.pack || '—'}</td><td>{item.batchNo || '—'}</td><td>{date(item.expiryDate)}</td><td className="num">{item.packs || item.qty || 0} + {item.freePacks || item.freeQty || 0} free</td><td className="num">{Number(item.qty || 0) + Number(item.freeQty || 0)}</td><td className="num">{item.saleRate != null || item.rate != null ? money(item.saleRate ?? item.rate) : '—'}</td><td className="num">{item.effectiveUnitCost != null ? money(item.effectiveUnitCost) : '—'}</td><td className="num">{item.oldMrp != null ? money(item.oldMrp) : '—'}</td><td className="num">{item.mrp != null ? money(item.mrp) : '—'}</td><td className="num">{item.gstPercent != null ? `${item.gstPercent}%` : '—'}</td><td className="num">{item.lineTotal != null ? money(item.lineTotal) : '—'}</td></tr>)}</tbody>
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
          <div className="tabs" role="tablist" aria-label="Stock import format">
            <button type="button" role="tab" aria-selected={stockImportMode === 'EXCEL'}
              className={stockImportMode === 'EXCEL' ? 'on' : ''} onClick={() => setStockImportMode('EXCEL')}>
              Stock Import Excel
            </button>
            <button type="button" role="tab" aria-selected={stockImportMode === 'PDF'}
              className={stockImportMode === 'PDF' ? 'on' : ''} onClick={() => setStockImportMode('PDF')}>
              Stock Import PDF
            </button>
          </div>
          {stockImportMode === 'EXCEL' && (
            <form onSubmit={(event) => event.preventDefault()} className="stack">
              <Field label="Select supplier" full>
                <select required value={stockImportSupplierId} onChange={(event) => {
                  const supplierId = event.target.value;
                  setStockImportSupplierId(supplierId);
                  setStockImportPreview(null);
                  if (supplierId && stockFile) previewStockExcel(stockFile, supplierId);
                }}>
                  <option value="">Select a supplier</option>
                  {suppliers.map((supplier) => (
                    <option key={supplier.id} value={supplier.id}>
                      {supplier.name}{supplier.gstin ? ` · ${supplier.gstin}` : ''}
                    </option>
                  ))}
                </select>
              </Field>
              <Field label="Stock Excel workbook" full>
                <input type="file" accept=".xlsx" required disabled={stockImporting || !stockImportSupplierId} onChange={(event) => {
                  const file = event.target.files?.[0] || null;
                  setStockFile(file);
                  setStockImportPreview(null);
                  setStockImportError('');
                  if (file && stockImportSupplierId) previewStockExcel(file, stockImportSupplierId);
                }} />
              </Field>
              <p className="import-help">Select the supplier from your supplier list. Invoice number and date are read from the workbook. No stock is saved until you confirm the preview.</p>
              {stockImportPreview && (
                <div className="import-resolution-panel">
                  {stockImportPreview.duplicateInvoice && (
                    <div className="alert err">Invoice {stockImportPreview.supplierInvoiceNo} from {stockImportPreview.supplierName} has already been imported. This invoice cannot add stock twice.</div>
                  )}
                  <SupplierDetails supplier={suppliers.find((supplier) => supplier.id === stockImportPreview.supplierId)} />
                  <div className="purchase-detail-summary">
                    <p>Supplier invoice no. <b>{stockImportPreview.supplierInvoiceNo}</b> · Invoice date <b>{date(stockImportPreview.invoiceDate)}</b></p>
                  </div>
                  <div className="alert ok">
                    Previewed {stockImportPreview.totalRows} stock rows. {stockImportPreview.unmatchedMedicines.length
                      ? `${stockImportPreview.unmatchedMedicines.length} new medicine records will be created automatically.`
                      : 'All medicines match the catalogue.'}
                  </div>
                  {stockImportPreview.unmatchedMedicines.length > 0 && (
                    <>
                      <div className="alert warn">New records default to Available (OTC, without prescription restrictions) so the import can continue. Review and set each medicine's correct schedule on Medicines before dispensing; prescription rules apply after its schedule is updated.</div>
                      <ul className="import-new-medicine-list">
                        {stockImportPreview.unmatchedMedicines.map((item) => (
                          <li key={item.name}>
                            {item.name}
                            <small>
                              {item.suggestedGenericName ? ` · Salt: ${item.suggestedGenericName}` : ''}
                              {item.suggestedUnitsPerPack ? ` · ${item.suggestedUnitsPerPack} units/pack` : ' · 1 unit/pack'}
                              {item.suggestedGstPercent != null ? ` · ${Number(item.suggestedGstPercent)}% GST` : ' · 0% GST'}
                            </small>
                          </li>
                        ))}
                      </ul>
                    </>
                  )}
                  <Field label="Quantity and rate unit">
                    <select value={stockQuantityUnit} onChange={(e) => setStockQuantityUnit(e.target.value)}>
                      <option value="BASE_UNIT">Stock base units</option>
                      <option value="PACK">Packs / strips</option>
                    </select>
                  </Field>
                  <p className="import-help">The workbook suggests {stockImportPreview.quantityUnit === 'PACK' ? 'packs/strips' : 'stock base units'} from its Instructions sheet. Confirm the unit used for Qty and PTR.</p>
                  {!canAddMedicine && stockImportPreview.unmatchedMedicines.length > 0 && (
                    <div className="alert warn">Only Admin or Manager can import this workbook because new medicine records need to be created.</div>
                  )}
                </div>
              )}
              <div className="row">
                <span className="grow" />
                {stockImportPreview && <button type="button" className="btn" onClick={commitStockImport}
                  disabled={stockImporting || !canCommitStockImport}>
                  {stockImporting ? 'Importing stock...' : 'Confirm and import stock'}
                </button>}
                {stockImporting && !stockImportPreview && <span className="muted">Reading workbook metadata and previewing rows...</span>}
              </div>
            </form>
          )}
          {stockImportMode === 'PDF' && (
            <form onSubmit={(event) => event.preventDefault()} className="stack">
              {!pdfPreview && (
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
                  {!pdfDraftsLoading && !pdfDrafts.length && <p className="muted">No saved invoice drafts.</p>}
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
              <label className="checkbox-row" style={{ display: 'flex', gap: 8, alignItems: 'center' }}>
                <input type="checkbox" checked={pdfUseAi} disabled={stockImporting || Boolean(pdfDraftId) || Boolean(pdfPreview)}
                  onChange={(event) => setPdfUseAi(event.target.checked)} />
                <span>Read this invoice with AI - works with any supplier layout</span>
              </label>
              {pdfUseAi && <div className="alert warn">The invoice page images will be read by the configured AI model to extract the invoice number, date and items. Always check the values before importing.</div>}
              <Field label="Scanned supplier invoice PDF" full>
                <input type="file" accept=".pdf,application/pdf" required={!pdfDraftId}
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
                  {' '}<button type="button" className="link" onClick={downloadPdfDraft}>Download original PDF</button>
                </div>
              )}
              {pdfDraftMessage && <div className="alert ok" role="status">{pdfDraftMessage}</div>}
              {pdfDraftId && pdfDraftDirty && (
                <div className="alert warn" role="status">You have unsaved edits. Save this draft before importing or closing.</div>
              )}
              <p className="import-help">Select a supplier and upload the invoice. Extraction reads the eight line-item columns below. With AI on, the invoice number and date are filled in too; otherwise enter them manually. Saving this PDF records the invoice without receiving stock.</p>
              <div className="row">
                <span className="grow" />
                {stockImporting && !pdfPreview && <span className="muted">Reading invoice...</span>}
              </div>
              {pdfPreview && pdfInvoice && (
                <div className="import-resolution-panel">
                  {pdfInvoice.ocrWarnings?.map((warning) => <div className="alert warn" key={warning}>{warning}</div>)}
                  {pdfPreview.duplicateInvoice && (
                    <div className="alert err">Invoice {pdfInvoice.invoiceNo} from {pdfPreview.supplierName} has already been imported. This invoice cannot add stock twice.</div>
                  )}
                  <div className="form purchase-invoice-fields">
                    <Field label="Invoice number"><input value={pdfInvoice.invoiceNo || ''}
                      onChange={(event) => updatePdfInvoice('invoiceNo', event.target.value)} /></Field>
                    <Field label="Invoice date"><input type="date" value={pdfInvoice.invoiceDate || ''}
                      onChange={(event) => updatePdfInvoice('invoiceDate', event.target.value)} /></Field>
                  </div>
                  {pdfInvoice.aiAssisted && (
                    <>
                      <div className="alert warn">AI assisted with this extraction, so the invoice page image was sent to the configured AI service. Compare every AI-assisted field, including orange-highlighted table values, with the original PDF. No AI value is trusted automatically.</div>
                      <label className="pdf-review-confirm">
                        <input type="checkbox" checked={Boolean(pdfInvoice.reviewConfirmed)}
                          onChange={(event) => updatePdfInvoice('reviewConfirmed', event.target.checked)} />
                        I verified the AI-assisted values against the original invoice.
                      </label>
                    </>
                  )}
                  {pdfInvoice.lines.some(hasMissingPdfLineValues) && (
                    <div className="alert warn">Missing or unreadable values are returned as null and highlighted. Verify or enter each highlighted value from the original invoice before saving.</div>
                  )}
                  <div className="pdf-table-scroll-toolbar">
                    <p>Review the eight extracted line-item fields. Scroll horizontally if needed.</p>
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
                          <tr key={index}>
                            {supplierPdfReviewColumns.map((column) => (
                              <td key={column.field} className={column.className || ''}>
                                {updatePdfLineField(index, line, column.field, column.type)}
                              </td>
                            ))}
                          </tr>
                        ))}
                      </tbody>
                    </table>
                  </div>
                  <div className="row">
                    <button type="button" className="btn ghost" aria-live="polite"
                      disabled={pdfDraftSaving || pdfStockImporting
                        || (!pdfDraftId && (!pdfFile || stockImporting || !pdfPreview?.invoice))}
                      onClick={savePdfDraft}>
                      {pdfDraftSaving ? `Saving to database... ${pdfDraftProgress}%`
                        : pdfDraftId ? 'Save draft changes' : 'Save draft (no stock change)'}
                      {pdfDraftSaving && (
                        <span className="pdf-draft-progress" role="progressbar" aria-label="Saving invoice draft"
                          aria-valuemin={0} aria-valuemax={100} aria-valuenow={pdfDraftProgress}>
                          <span className={pdfDraftProgress ? '' : 'indeterminate'}
                            style={pdfDraftProgress ? { width: `${pdfDraftProgress}%` } : undefined} />
                        </span>
                      )}
                    </button>
                    <span className="grow" />
                  </div>
                  <p className="import-help">Only the eight displayed line fields are extracted. Footer totals, taxes, free quantity, and pack details are not read; stock is not received from this PDF import.</p>
                  <div className="row">
                    <span className="grow" />
                    <button type="button" className="btn" aria-live="polite"
                      disabled={pdfDraftSaving || pdfStockImporting || stockImporting
                        || !pdfInvoice.invoiceNo?.trim() || !pdfInvoice.invoiceDate || !pdfInvoice.lines?.length}
                      onClick={handlePdfImportClick}>
                      {pdfDraftSaving ? `Saving draft... ${pdfDraftProgress}%`
                        : pdfStockImporting ? 'Saving invoice...'
                          : 'Save invoice (no stock)'}
                      {pdfDraftSaving && (
                        <span className="pdf-draft-progress" role="progressbar" aria-label="Saving invoice draft"
                          aria-valuemin={0} aria-valuemax={100} aria-valuenow={pdfDraftProgress}>
                          <span className={pdfDraftProgress ? '' : 'indeterminate'}
                            style={pdfDraftProgress ? { width: `${pdfDraftProgress}%` } : undefined} />
                        </span>
                      )}
                    </button>
                  </div>
                </div>
              )}
            </form>
          )}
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

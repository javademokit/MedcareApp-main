import { useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import api, { errMsg } from '../api';
import { useAuth } from '../auth';
import { date, money } from '../fmt';
import { Empty, Field, Modal } from '../components/ui';

const blankItem = { medicineId: '', batchNo: '', mfgDate: '', expiryDate: '', packs: 1, freePacks: 0, rate: '', mrp: '', discountPercent: 0 };
const localDateString = (value) => `${value.getFullYear()}-${String(value.getMonth() + 1).padStart(2, '0')}-${String(value.getDate()).padStart(2, '0')}`;
const today = localDateString(new Date());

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
  const navigate = useNavigate();
  const [list, setList] = useState([]);
  const [purchasePage, setPurchasePage] = useState({ page: 0, pageSize: 25, total: 0, netTotal: 0, paidTotal: 0, balanceTotal: 0 });
  const [purchaseError, setPurchaseError] = useState('');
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
  const [supplierTotals, setSupplierTotals] = useState({});
  const [reportError, setReportError] = useState('');
  const [suppliers, setSuppliers] = useState([]);
  const [supplierSearch, setSupplierSearch] = useState('');
  const [supplierError, setSupplierError] = useState('');
  const [meds, setMeds] = useState([]);
  const [stockImporting, setStockImporting] = useState(false);
  const [stockImportError, setStockImportError] = useState('');
  const [stockImportResult, setStockImportResult] = useState(null);
  const [stockImportOpen, setStockImportOpen] = useState(false);
  const [stockFile, setStockFile] = useState(null);
  const [stockImportPreview, setStockImportPreview] = useState(null);
  const [stockQuantityUnit, setStockQuantityUnit] = useState('BASE_UNIT');
  const [stockMedicineResolutions, setStockMedicineResolutions] = useState([]);
  const [stockHeader, setStockHeader] = useState({ supplierId: '', supplierInvoiceNo: '', invoiceDate: today });
  const [open, setOpen] = useState(false);
  const [sup, setSup] = useState(null);
  const [supplierNeedsConfirm, setSupplierNeedsConfirm] = useState(false);
  const [h, setH] = useState({ supplierId: '', supplierInvoiceNo: '', invoiceDate: today, dueDate: '' });
  const [items, setItems] = useState([{ ...blankItem }]);
  const [err, setErr] = useState('');
  const selectedStockSupplier = suppliers.find((supplier) => supplier.id === stockHeader.supplierId);
  const selectedReceiveSupplier = suppliers.find((supplier) => supplier.id === h.supplierId);
  const manualTotals = items.reduce((totals, item) => {
    const gross = Number(item.rate || 0) * Number(item.packs || 0);
    const discount = gross * Number(item.discountPercent || 0) / 100;
    const taxable = Math.max(0, gross - discount);
    const medicine = meds.find((row) => row.id === item.medicineId);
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

  const loadPurchases = async (overrides = {}) => {
    setPurchaseError('');
    try {
      const { data } = await api.get('/purchases', { params: { ...filters, ...overrides, pageSize: filters.pageSize } });
      setList(data.purchases || []);
      setPurchasePage({
        page: data.page, pageSize: data.pageSize, total: data.total,
        netTotal: data.netTotal, paidTotal: data.paidTotal, balanceTotal: data.balanceTotal,
      });
    } catch (error) {
      setPurchaseError(errMsg(error));
    }
  };
  const loadSupplierRevenue = async (selection = revenuePeriod) => {
    setSupplierRevenueError('');
    try {
      const params = { year: Number(selection.year) };
      if (selection.interval === 'MONTHLY') params.month = Number(selection.month);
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
    loadPurchaseReports();
    loadSupplierRevenue();
  };
  useEffect(load, []);
  useEffect(() => { loadPurchases(); }, [filters]);
  const setItem = (i, p) => setItems((a) => a.map((x, j) => (j === i ? { ...x, ...p } : x)));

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
  const loadPurchaseReports = async () => {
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
      const [summary, daily, monthly, vendors, allVendors] = await Promise.all([
        api.get('/reports/purchases/summary'),
        api.get('/reports/purchases/daily', { params }),
        api.get('/reports/purchases/monthly', { params }),
        api.get('/reports/purchases/vendor-wise', { params }),
        api.get('/reports/purchases/vendors'),
      ]);
      setPurchaseReports({ summary: summary.data, daily: daily.data, monthly: monthly.data, vendors: vendors.data });
      setSupplierTotals(Object.fromEntries(allVendors.data.map((vendor) => [vendor.supplierId, vendor])));
    } catch (error) {
      setReportError(errMsg(error));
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

  const importStockExcel = async (event) => {
    event.preventDefault();
    setStockImportError('');
    setStockImporting(true);
    const formData = new FormData();
    formData.append('supplierId', stockHeader.supplierId);
    formData.append('supplierInvoiceNo', stockHeader.supplierInvoiceNo);
    formData.append('invoiceDate', stockHeader.invoiceDate);
    formData.append('file', stockFile);
    try {
      const { data } = await api.post('/purchases/import/preview', formData);
      setStockImportPreview(data);
      setStockQuantityUnit(data.quantityUnit || 'BASE_UNIT');
      setStockMedicineResolutions((data.unmatchedMedicines || []).map((item) => {
        const dosageForm = /\b(tablet|capsule|syrup|suspension|injection|cream|ointment|drops)\b/i.exec(item.name)?.[1] || '';
        return {
          sourceName: item.name, rowNumbers: item.rowNumbers || [], mode: 'MAP', medicineId: '',
          brandName: item.name, genericName: '', manufacturer: '', dosageForm,
          unitsPerPack: item.suggestedUnitsPerPack ? String(item.suggestedUnitsPerPack) : '',
          gstPercent: item.suggestedGstPercent == null ? '' : String(Number(item.suggestedGstPercent)),
          schedule: '', storage: 'ROOM', reorderLevel: '0', hsnCode: '', barcode: '',
        };
      }));
    } catch (e) {
      setStockImportError(errMsg(e));
    } finally {
      setStockImporting(false);
    }
  };

  const updateStockMedicineResolution = (sourceName, patch) => {
    setStockMedicineResolutions((current) => current.map((item) =>
      item.sourceName === sourceName ? { ...item, ...patch } : item));
  };

  const canCommitStockImport = Boolean(stockImportPreview && stockFile
    && stockHeader.supplierId && stockHeader.supplierInvoiceNo.trim() && stockHeader.invoiceDate)
    && stockMedicineResolutions.every((item) => item.mode === 'MAP'
      ? Boolean(item.medicineId)
      : item.brandName.trim() && Number.isInteger(Number(item.unitsPerPack)) && Number(item.unitsPerPack) >= 1
        && item.gstPercent !== '' && Boolean(item.schedule));

  const commitStockImport = async () => {
    setStockImportError('');
    setStockImportResult(null);
    setStockImporting(true);
    const formData = new FormData();
    formData.append('supplierId', stockHeader.supplierId);
    formData.append('supplierInvoiceNo', stockHeader.supplierInvoiceNo);
    formData.append('invoiceDate', stockHeader.invoiceDate);
    formData.append('quantityUnit', stockQuantityUnit);
    formData.append('file', stockFile);
    formData.append('medicineResolutions', JSON.stringify(stockMedicineResolutions.map((item) => ({
      sourceName: item.sourceName,
      medicineId: item.mode === 'MAP' ? item.medicineId : null,
      createMedicine: item.mode === 'CREATE' ? {
        brandName: item.brandName.trim(),
        genericName: item.genericName.trim() || null,
        manufacturer: item.manufacturer.trim() || null,
        dosageForm: item.dosageForm.trim() || null,
        unitsPerPack: Number(item.unitsPerPack),
        hsnCode: item.hsnCode.trim() || null,
        gstPercent: Number(item.gstPercent),
        schedule: item.schedule,
        storage: item.storage || 'ROOM',
        reorderLevel: Number(item.reorderLevel || 0),
        barcode: item.barcode.trim() || null,
        patientGroup: null,
        dosingRules: null,
      } : null,
    }))));
    try {
      const { data } = await api.post('/purchases/import', formData);
      setStockImportOpen(false);
      setStockFile(null);
      setStockImportPreview(null);
      setStockMedicineResolutions([]);
      setStockHeader((current) => ({ ...current, supplierInvoiceNo: '', invoiceDate: today }));
      setStockImportResult(data);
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

  const saveSupplier = async (e, allowDuplicate = false) => {
    e?.preventDefault();
    try {
      const request = { ...sup, allowDuplicate };
      const { data } = sup.id
        ? await api.put(`/suppliers/${sup.id}`, request)
        : await api.post('/suppliers', request);
      setSup(null);
      setSupplierNeedsConfirm(false);
      setH((x) => ({ ...x, supplierId: data.id }));
      await loadSuppliers();
    }
    catch (x) {
      const message = errMsg(x);
      setErr(message);
      setSupplierNeedsConfirm(x.response?.status === 409 && message.includes('Possible duplicate supplier'));
    }
  };

  const submit = async (e) => {
    e.preventDefault(); setErr('');
    try {
      await api.post('/purchases/grn', {
        ...h,
        dueDate: h.dueDate || null,
        items: items.map((i) => ({
          ...i, packs: +i.packs, freePacks: +i.freePacks, rate: +i.rate, mrp: +i.mrp,
          discountPercent: Number(i.discountPercent || 0), mfgDate: i.mfgDate || null,
        })),
      });
      setOpen(false); setItems([{ ...blankItem }]); load();
    } catch (x) { setErr(errMsg(x)); }
  };

  return (
    <>
      <div className="head">
        <h1>Purchases</h1>
        <div className="row">
          {canEdit && (
            <>
              <button className="btn" onClick={() => {
                setStockImportError('');
                setStockImportResult(null);
                setStockFile(null);
                setStockImportPreview(null);
                setStockMedicineResolutions([]);
                setStockImportOpen(true);
              }}>
                Import stock Excel
              </button>
            </>
          )}
          {canEdit && <button className="btn" onClick={() => { setErr(''); setOpen(true); }}>Manual stock entry</button>}
          {canAddMedicine && <button className="btn ghost" onClick={() => navigate('/medicines')}>Manage medicines</button>}
          {canEdit && <details className="more-actions">
            <summary className="btn ghost">More</summary>
            <div className="more-actions-menu">
              <button className="link" onClick={downloadStockTemplate}>Download stock template</button>
              <button className="link" onClick={() => { setErr(''); setSupplierNeedsConfirm(false); setSup({ name: '', gstin: '', drugLicenceNo: '', email: '', phone: '', address: '' }); }}>Add supplier</button>
            </div>
          </details>}
        </div>
      </div>
      <div className="import-help">Catalogue actions are on Medicines. Import stock Excel creates supplier invoices and batches; unmatched medicines are reported before the invoice is accepted.</div>
      {stockImportError && !stockImportOpen && <div className="alert err" role="alert">{stockImportError}</div>}
      {stockImportResult && (
        <div className="alert ok" role="status">
          <b>Invoice {stockImportResult.supplierInvoiceNo} received from {stockImportResult.supplierName}.</b>
          <div>{stockImportResult.items?.length || 0} line items · Total {money(stockImportResult.total)}. Stock is now available to inventory and POS.</div>
        </div>
      )}
      {purchaseError && <div className="alert err" role="alert">{purchaseError}</div>}
      <section className="panel">
        <div className="ledger purchase-ledger">
          <div><span>Filtered invoices</span><b>{purchasePage.total}</b></div>
          <div><span>Net amount</span><b>{money(purchasePage.netTotal)}</b></div>
          <div><span>Paid</span><b>{money(purchasePage.paidTotal)}</b></div>
          <div><span>Outstanding</span><b>{money(purchasePage.balanceTotal)}</b></div>
        </div>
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
          <label className="f">Source<select value={filters.source} onChange={(e) => setFilters({ ...filters, source: e.target.value, page: 0 })}><option value="">All sources</option><option value="MANUAL">Manual</option><option value="EXCEL_IMPORT">Excel import</option></select></label>
          <label className="f">Invoice search<input value={filters.q} onChange={(e) => setFilters({ ...filters, q: e.target.value, page: 0 })} placeholder="Invoice number" /></label>
          <label className="f">Sort by<select value={filters.sort || 'invoiceDate'} onChange={(e) => setFilters({ ...filters, sort: e.target.value })}><option value="invoiceDate">Invoice date</option><option value="receivedDate">Received date</option><option value="supplierName">Supplier</option><option value="supplierInvoiceNo">Invoice no.</option><option value="total">Net amount</option><option value="amountPaid">Paid</option></select></label>
          <label className="f">Order<select value={filters.direction || 'desc'} onChange={(e) => setFilters({ ...filters, direction: e.target.value })}><option value="desc">Newest first</option><option value="asc">Oldest first</option></select></label>
          <button type="button" className="btn ghost sm" onClick={() => setFilters({ from: '', to: '', supplierId: '', status: '', source: '', q: '', page: 0, pageSize: 25 })}>Clear filters</button>
        </form>
        <div className="scroll">
          <table className="tbl">
            <thead><tr><th>Invoice date</th><th>Received</th><th>Supplier</th><th>Invoice no.</th><th className="num">Items</th><th className="num">Net amount</th><th className="num">Paid</th><th className="num">Balance</th><th>Payment</th><th>Source</th><th>Entered by</th><th>Actions</th></tr></thead>
            <tbody>
              {list.map((g) => (
                <tr key={g.id}>
                  <td>{date(g.invoiceDate || g.receivedDate || g.createdAt)}</td><td>{date(g.receivedDate || g.createdAt)}</td><td>{g.supplierName}</td><td>{g.supplierInvoiceNo}</td>
                  <td className="num">{g.items?.length || 0}</td><td className="num">{money(g.total)}</td><td className="num">{money(g.amountPaid || 0)}</td>
                  <td className="num">{money(Number(g.total || 0) - Number(g.amountPaid || 0))}</td><td><span className={`badge ${g.status === 'VOIDED' ? 'RECALLED' : g.paymentStatus || 'UNPAID'}`}>{g.status === 'VOIDED' ? 'VOIDED' : g.paymentStatus || 'UNPAID'}</span></td>
                  <td>{g.source === 'EXCEL_IMPORT' ? 'Excel' : 'Manual'}{g.status === 'VOIDED' && <span className="badge RECALLED">Voided</span>}</td><td>{g.createdBy}</td>
                  <td className="row"><button className="link" onClick={() => openPurchase(g.id)}>View</button>
                    {canEdit && g.status !== 'VOIDED' && Number(g.amountPaid || 0) < Number(g.total || 0) && <button className="link" onClick={() => { setPaymentTarget(g); setPaymentForm({ amount: '', paymentDate: today, mode: 'UPI', referenceNo: '', notes: '' }); }}>Payment</button>}
                    {isAdmin && g.status !== 'VOIDED' && <button className="link" onClick={() => voidPurchase(g)}>Void</button>}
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

      <section className="supplier-directory">
        <h2>Suppliers</h2>
        {supplierError && <div className="alert err" role="alert">{supplierError}</div>}
        <div className="row supplier-filter">
          <label className="f">Search suppliers<input value={supplierSearch} onChange={(e) => setSupplierSearch(e.target.value)} placeholder="Name, GSTIN, phone" /></label>
        </div>
        <div className="scroll">
          <table className="tbl">
            <thead><tr><th>Name</th><th>GSTIN</th><th>Drug licence no.</th><th>Email</th><th>Phone</th><th className="num">Purchased</th><th className="num">Outstanding</th><th>Address</th><th>Status</th>{canEdit && <th>Actions</th>}</tr></thead>
            <tbody>
              {suppliers.filter((supplier) => {
                const search = supplierSearch.trim().toLowerCase();
                return !search || [supplier.name, supplier.gstin, supplier.phone].some((value) => value?.toLowerCase().includes(search));
              }).map((supplier) => (
                <tr key={supplier.id}>
                  <td><button className="link" onClick={() => setFilters({ ...filters, supplierId: supplier.id, page: 0 })}>{supplier.name}</button> {supplier.invalidDetails?.length > 0 && <span className="badge invalid" title={supplier.invalidDetails.join(' ')}>Invalid details</span>}</td>
                  <td>{supplier.gstin || '-'}</td>
                  <td>{supplier.drugLicenceNo || '-'}</td>
                  <td>{supplier.email || '-'}</td>
                  <td>{supplier.phone || '-'}</td>
                  <td className="num">{money(supplierTotals[supplier.id]?.purchased || 0)}</td>
                  <td className="num">{money(supplierTotals[supplier.id]?.outstanding || 0)}</td>
                  <td>{supplier.address || '-'}</td>
                  <td><span className={`badge ${supplier.active === false ? 'RECALLED' : 'ACTIVE'}`}>{supplier.active === false ? 'Inactive' : 'Active'}</span></td>
                  {canEdit && <td className="row">
                    <button className="link" onClick={() => { setErr(''); setSupplierNeedsConfirm(false); setSup({ ...supplier }); }}>Edit</button>
                    {hasRole('ADMIN', 'MANAGER') && supplier.active !== false && <button className="link" onClick={async () => {
                      try {
                        await api.patch(`/suppliers/${supplier.id}/deactivate`);
                        await loadSuppliers();
                      } catch (error) {
                        setSupplierError(errMsg(error));
                      }
                    }}>Deactivate</button>}
                  </td>}
                </tr>
              ))}
            </tbody>
          </table>
          {!supplierError && !suppliers.length && <Empty>No suppliers added yet. Use Add supplier to create one.</Empty>}
        </div>
      </section>

      <section className="panel purchase-reports">
        <div className="head">
          <div><h2>Purchase reports</h2><small>Daily, monthly and vendor-wise · last 30 days</small></div>
          <button className="btn ghost sm" onClick={loadPurchaseReports}>Load reports</button>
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
            <div className="scroll">
              <h3>Vendor-wise purchases</h3>
              <table className="tbl"><thead><tr><th>Supplier</th><th>GSTIN</th><th className="num">Invoices</th><th className="num">Purchased</th><th className="num">Paid</th><th className="num">Due</th></tr></thead>
                <tbody>{purchaseReports.vendors.map((row) => <tr key={row.supplierId}><td>{row.supplierName}</td><td>{row.gstin || '—'}</td><td className="num">{row.invoices}</td><td className="num">{money(row.purchased)}</td><td className="num">{money(row.paid)}</td><td className="num">{money(row.outstanding)}</td></tr>)}</tbody>
              </table>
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

      {sup && (
        <Modal title={sup.id ? 'Edit supplier' : 'Add supplier'} onClose={() => setSup(null)}>
          {err && <div className="alert err">{err}</div>}
          <form className="form" onSubmit={(event) => saveSupplier(event)}>
            <Field label="Name" full><input required value={sup.name} onChange={(e) => setSup({ ...sup, name: e.target.value })} /></Field>
            <Field label="GSTIN"><input required maxLength={15} value={sup.gstin || ''} placeholder="29ABCDE1234F1Z5" onChange={(e) => setSup({ ...sup, gstin: e.target.value.toUpperCase() })} /></Field>
            <Field label="Drug licence no."><input required minLength={5} maxLength={30} value={sup.drugLicenceNo || ''} onChange={(e) => setSup({ ...sup, drugLicenceNo: e.target.value.toUpperCase() })} /></Field>
            <Field label="Email"><input type="email" value={sup.email || ''} onChange={(e) => setSup({ ...sup, email: e.target.value })} /></Field>
            <Field label="Phone"><input type="tel" required value={sup.phone || ''} placeholder="8095042235" onChange={(e) => setSup({ ...sup, phone: e.target.value })} /></Field>
            <Field label="Address" full><input required value={sup.address || ''} onChange={(e) => setSup({ ...sup, address: e.target.value })} /></Field>
            <div className="full row">
              <button className="btn">{sup.id ? 'Update supplier' : 'Save supplier'}</button>
              {isAdmin && supplierNeedsConfirm && <button type="button" className="btn ghost" onClick={(event) => saveSupplier(event, true)}>Save anyway</button>}
            </div>
          </form>
        </Modal>
      )}

      {detail?.purchase && (
        <Modal title={`Purchase ${detail.purchase.supplierInvoiceNo}`} wide onClose={() => setDetail(null)}>
          <div className="purchase-detail-summary">
            <p><b>{detail.purchase.supplierName}</b> · Invoice date {date(detail.purchase.invoiceDate)} · Received {date(detail.purchase.receivedDate)}</p>
            <p>Supplier GSTIN {detail.purchase.supplierGstin || '—'} · Licence {detail.purchase.supplierDrugLicenceNo || '—'}</p>
            <p>Subtotal {money(detail.purchase.subtotal)} · Discount {money(detail.purchase.discountAmount)} · CGST {money(detail.purchase.cgstAmount)} · SGST {money(detail.purchase.sgstAmount)} · IGST {money(detail.purchase.igstAmount)} · Total <b>{money(detail.purchase.total)}</b></p>
            <p>Paid {money(detail.purchase.amountPaid)} · Outstanding {money(Number(detail.purchase.total || 0) - Number(detail.purchase.amountPaid || 0))} · {detail.purchase.paymentStatus}</p>
          </div>
          <div className="scroll">
            <table className="tbl"><thead><tr><th>Medicine</th><th>Batch</th><th>Expiry</th><th className="num">Qty</th><th className="num">Free</th><th className="num">Rate</th><th className="num">GST</th><th className="num">Line total</th></tr></thead>
              <tbody>{detail.purchase.items?.map((item, index) => <tr key={`${item.batchNo}-${index}`}><td>{item.medicineName}</td><td>{item.batchNo}</td><td>{date(item.expiryDate)}</td><td className="num">{item.qty ?? item.packs}</td><td className="num">{item.freeQty ?? item.freePacks}</td><td className="num">{money(item.purchaseRate ?? item.rate)}</td><td className="num">{item.gstPercent}%</td><td className="num">{money(item.lineTotal || 0)}</td></tr>)}</tbody>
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
            <Field label="Reference no."><input value={paymentForm.referenceNo} onChange={(e) => setPaymentForm({ ...paymentForm, referenceNo: e.target.value })} /></Field>
            <Field label="Notes" full><input value={paymentForm.notes} onChange={(e) => setPaymentForm({ ...paymentForm, notes: e.target.value })} /></Field>
            <div className="full"><button className="btn">Save payment</button></div>
          </form>
        </Modal>
      )}

      {stockImportOpen && (
        <Modal title="Import supplier stock invoice" wide onClose={() => { if (!stockImporting) setStockImportOpen(false); }}>
          {stockImportError && <div className="alert err" role="alert">{stockImportError}</div>}
          <form onSubmit={importStockExcel} className="stack">
            <div className="form purchase-invoice-fields">
              <Field label="Supplier" full><select required value={stockHeader.supplierId} onChange={(e) => { setStockImportPreview(null); setStockHeader({ ...stockHeader, supplierId: e.target.value }); }}><option value="">Select supplier</option>{suppliers.map((s) => <option key={s.id} value={s.id}>{s.name}{s.gstin ? ` · ${s.gstin}` : ''}</option>)}</select></Field>
              <SupplierDetails supplier={selectedStockSupplier} className="full" />
              <Field label="Supplier invoice no."><input required value={stockHeader.supplierInvoiceNo} onChange={(e) => { setStockImportPreview(null); setStockHeader({ ...stockHeader, supplierInvoiceNo: e.target.value }); }} /></Field>
              <Field label="Invoice date"><input type="date" required value={stockHeader.invoiceDate} onChange={(e) => { setStockImportPreview(null); setStockHeader({ ...stockHeader, invoiceDate: e.target.value }); }} /></Field>
            </div>
            <Field label="Stock Excel workbook" full>
              <input type="file" accept=".xlsx" required onChange={(e) => { setStockFile(e.target.files?.[0] || null); setStockImportPreview(null); setStockMedicineResolutions([]); }} />
            </Field>
            <p className="import-help">Preview the workbook first. Supplier and invoice values must match the selections above. No stock or medicines are saved until you confirm the import.</p>
            {stockImportPreview && (
              <div className="import-resolution-panel">
                <div className="alert ok">
                  Previewed {stockImportPreview.totalRows} stock rows. {stockImportPreview.unmatchedMedicines.length
                    ? `${stockImportPreview.unmatchedMedicines.length} medicine names need resolution.`
                    : 'All medicines match the catalogue.'}
                </div>
                <Field label="Quantity and rate unit">
                  <select value={stockQuantityUnit} onChange={(e) => setStockQuantityUnit(e.target.value)}>
                    <option value="BASE_UNIT">Stock base units</option>
                    <option value="PACK">Packs / strips</option>
                  </select>
                </Field>
                <p className="import-help">The workbook suggests {stockImportPreview.quantityUnit === 'PACK' ? 'packs/strips' : 'stock base units'} from its Instructions sheet. Confirm the unit used for Qty and PTR.</p>
                {stockMedicineResolutions.map((item) => (
                  <div className="import-medicine-resolution" key={item.sourceName}>
                    <div className="import-medicine-title">
                      <b>{item.sourceName}</b>
                      <small>Workbook row{item.rowNumbers.length === 1 ? '' : 's'} {item.rowNumbers.join(', ')}</small>
                    </div>
                    <Field label="Resolve by">
                      <select value={item.mode} onChange={(e) => updateStockMedicineResolution(item.sourceName, { mode: e.target.value, medicineId: '' })}>
                        <option value="MAP">Map to an existing medicine</option>
                        {canAddMedicine && <option value="CREATE">Create a new medicine</option>}
                      </select>
                    </Field>
                    {item.mode === 'MAP' ? (
                      <Field label="Existing catalogue medicine" full>
                        <select value={item.medicineId} onChange={(e) => updateStockMedicineResolution(item.sourceName, { medicineId: e.target.value })}>
                          <option value="">Select a medicine</option>
                          {meds.filter((medicine) => medicine.active).map((medicine) => (
                            <option key={medicine.id} value={medicine.id}>
                              {medicine.brandName} · {medicine.unitsPerPack} units/pack
                            </option>
                          ))}
                        </select>
                      </Field>
                    ) : (
                      <div className="form purchase-invoice-fields import-new-medicine">
                        <Field label="Catalogue brand name"><input required value={item.brandName} onChange={(e) => updateStockMedicineResolution(item.sourceName, { brandName: e.target.value })} /></Field>
                        <Field label="Generic name"><input value={item.genericName} onChange={(e) => updateStockMedicineResolution(item.sourceName, { genericName: e.target.value })} /></Field>
                        <Field label="Dosage form"><input value={item.dosageForm} onChange={(e) => updateStockMedicineResolution(item.sourceName, { dosageForm: e.target.value })} /></Field>
                        <Field label="Units per pack"><input type="number" min="1" required value={item.unitsPerPack} onChange={(e) => updateStockMedicineResolution(item.sourceName, { unitsPerPack: e.target.value })} /></Field>
                        <Field label="GST %"><select required value={item.gstPercent} onChange={(e) => updateStockMedicineResolution(item.sourceName, { gstPercent: e.target.value })}><option value="">Select GST</option>{[0, 5, 12, 18, 28].map((rate) => <option key={rate} value={rate}>{rate}%</option>)}</select></Field>
                        <Field label="Schedule"><select required value={item.schedule} onChange={(e) => updateStockMedicineResolution(item.sourceName, { schedule: e.target.value })}><option value="">Select schedule</option>{['OTC', 'G', 'H', 'H1', 'X', 'NDPS'].map((schedule) => <option key={schedule} value={schedule}>{schedule}</option>)}</select></Field>
                      </div>
                    )}
                  </div>
                ))}
                {!canAddMedicine && stockMedicineResolutions.some((item) => item.mode === 'CREATE') && (
                  <div className="alert warn">Only Admin or Manager can create catalogue medicines. Map each row to an existing medicine or ask an Admin to import it.</div>
                )}
              </div>
            )}
            <div className="row">
              <span className="grow" />
              {stockImportPreview && <button type="button" className="btn" onClick={commitStockImport}
                disabled={stockImporting || !canCommitStockImport}>
                {stockImporting ? 'Importing stock...' : 'Confirm and import stock'}
              </button>}
              <button className="btn ghost" disabled={stockImporting || !stockFile}>
                {stockImporting ? 'Checking workbook...' : 'Preview stock workbook'}
              </button>
            </div>
          </form>
        </Modal>
      )}

      {open && (
        <Modal title="Manual stock entry against a supplier invoice" wide onClose={() => setOpen(false)}>
          {err && <div className="alert err">{err}</div>}
          <form onSubmit={submit} className="stack">
            <div className="form purchase-invoice-fields">
              <Field label="Supplier" full><select required value={h.supplierId} onChange={(e) => setH({ ...h, supplierId: e.target.value })}><option value="">Select supplier</option>{suppliers.map((s) => <option key={s.id} value={s.id}>{s.name}{s.gstin ? ` · ${s.gstin}` : ''}</option>)}</select></Field>
              <SupplierDetails supplier={selectedReceiveSupplier} className="full" />
              <Field label="Supplier invoice no."><input required value={h.supplierInvoiceNo} onChange={(e) => setH({ ...h, supplierInvoiceNo: e.target.value })} /></Field>
              <Field label="Invoice date"><input type="date" required value={h.invoiceDate} onChange={(e) => setH({ ...h, invoiceDate: e.target.value })} /></Field>
              <Field label="Due date (optional)"><input type="date" min={h.invoiceDate} value={h.dueDate} onChange={(e) => setH({ ...h, dueDate: e.target.value })} /></Field>
            </div>
            <div className="scroll">
              <table className="tbl">
                <thead><tr><th>Medicine</th><th>Batch</th><th>Mfg</th><th>Expiry</th><th>Packs</th><th>Free</th><th>Rate/pack</th><th>MRP/pack</th><th>Disc %</th><th /></tr></thead>
                <tbody>
                  {items.map((it, i) => (
                    <tr key={i}>
                      <td style={{ minWidth: 170 }}><select required value={it.medicineId} onChange={(e) => setItem(i, { medicineId: e.target.value })}><option value="">Select</option>{meds.map((m) => <option key={m.id} value={m.id}>{m.brandName}</option>)}</select></td>
                      <td><input required style={{ width: 90 }} value={it.batchNo} onChange={(e) => setItem(i, { batchNo: e.target.value })} /></td>
                      <td><input type="date" value={it.mfgDate} onChange={(e) => setItem(i, { mfgDate: e.target.value })} /></td>
                      <td><input type="date" required value={it.expiryDate} onChange={(e) => setItem(i, { expiryDate: e.target.value })} /></td>
                      <td><input type="number" min="1" required style={{ width: 70 }} value={it.packs} onChange={(e) => setItem(i, { packs: e.target.value })} /></td>
                      <td><input type="number" min="0" style={{ width: 60 }} value={it.freePacks} onChange={(e) => setItem(i, { freePacks: e.target.value })} /></td>
                      <td><input type="number" step="0.01" min="0" required style={{ width: 80 }} value={it.rate} onChange={(e) => setItem(i, { rate: e.target.value })} /></td>
                      <td><input type="number" step="0.01" min="0" required style={{ width: 80 }} value={it.mrp} onChange={(e) => setItem(i, { mrp: e.target.value })} /></td>
                      <td><input type="number" min="0" max="100" step="0.01" style={{ width: 70 }} value={it.discountPercent} onChange={(e) => setItem(i, { discountPercent: e.target.value })} /></td>
                      <td>{items.length > 1 && <button type="button" className="link" onClick={() => setItems((a) => a.filter((_, j) => j !== i))}>Remove</button>}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
            <div className="row purchase-total-preview">
              <span>Subtotal {money(manualTotals.subtotal)}</span><span>Discount {money(manualTotals.discount)}</span>
              <span>Estimated GST {money(manualTotals.tax)}</span><b>Estimated total {money(manualTotals.total)}</b>
            </div>
            <div className="row">
              <button type="button" className="btn ghost" onClick={() => setItems((a) => [...a, { ...blankItem }])}>Add another item</button>
              <span className="grow" />
              <button className="btn">Save and add to stock</button>
            </div>
          </form>
        </Modal>
      )}
    </>
  );
}

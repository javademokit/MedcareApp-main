import { useEffect, useRef, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import api, { errMsg } from '../api';
import { useAuth } from '../auth';
import { date, money } from '../fmt';
import { Empty, Field, Modal } from '../components/ui';

const blankItem = { medicineId: '', batchNo: '', mfgDate: '', expiryDate: '', packs: 1, freePacks: 0, rate: '', mrp: '' };
const today = new Date().toISOString().slice(0, 10);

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
  const [suppliers, setSuppliers] = useState([]);
  const [supplierError, setSupplierError] = useState('');
  const [meds, setMeds] = useState([]);
  const [importing, setImporting] = useState(false);
  const [importError, setImportError] = useState('');
  const [importResult, setImportResult] = useState(null);
  const [stockImporting, setStockImporting] = useState(false);
  const [stockImportError, setStockImportError] = useState('');
  const [stockImportResult, setStockImportResult] = useState(null);
  const [stockImportOpen, setStockImportOpen] = useState(false);
  const [stockFile, setStockFile] = useState(null);
  const [stockHeader, setStockHeader] = useState({ supplierId: '', supplierInvoiceNo: '', invoiceDate: today });
  const [open, setOpen] = useState(false);
  const [sup, setSup] = useState(null);
  const [h, setH] = useState({ supplierId: '', supplierInvoiceNo: '', invoiceDate: today });
  const [items, setItems] = useState([{ ...blankItem }]);
  const [err, setErr] = useState('');
  const importInput = useRef(null);
  const selectedStockSupplier = suppliers.find((supplier) => supplier.id === stockHeader.supplierId);
  const selectedReceiveSupplier = suppliers.find((supplier) => supplier.id === h.supplierId);

  const loadSuppliers = async () => {
    try {
      const { data } = await api.get('/suppliers');
      setSuppliers(data);
      setSupplierError('');
    } catch (x) {
      setSupplierError(errMsg(x));
    }
  };

  const load = () => {
    api.get('/purchases').then((r) => setList(r.data)).catch(() => {});
    loadSuppliers();
    api.get('/medicines', { params: { limit: 500 } }).then((r) => setMeds(r.data));
  };
  useEffect(load, []);
  const setItem = (i, p) => setItems((a) => a.map((x, j) => (j === i ? { ...x, ...p } : x)));

  const downloadMedicineTemplate = async () => {
    setImportError('');
    try {
      const { data } = await api.get('/medicines/import-template', { responseType: 'blob' });
      const url = URL.createObjectURL(data);
      const link = document.createElement('a');
      link.href = url;
      link.download = 'medicine-import-template.xlsx';
      document.body.appendChild(link);
      link.click();
      link.remove();
      window.setTimeout(() => URL.revokeObjectURL(url), 1000);
    } catch (e) {
      setImportError(errMsg(e));
    }
  };

  const importMedicineExcel = async (event) => {
    const file = event.target.files?.[0];
    event.target.value = '';
    if (!file) return;
    setImportError('');
    setImportResult(null);
    setImporting(true);
    const formData = new FormData();
    formData.append('file', file);
    try {
      const { data } = await api.post('/medicines/import', formData);
      setImportResult(data);
      try {
        const { data: updatedMedicines } = await api.get('/medicines', { params: { limit: 500 } });
        setMeds(updatedMedicines);
      } catch (e) {
        setImportError(`Import completed, but the medicine list could not refresh: ${errMsg(e)}`);
      }
    } catch (e) {
      setImportError(errMsg(e));
    } finally {
      setImporting(false);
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
    setStockImportResult(null);
    setStockImporting(true);
    const formData = new FormData();
    formData.append('supplierId', stockHeader.supplierId);
    formData.append('supplierInvoiceNo', stockHeader.supplierInvoiceNo);
    formData.append('invoiceDate', stockHeader.invoiceDate);
    formData.append('file', stockFile);
    try {
      const { data } = await api.post('/purchases/import', formData);
      setStockImportOpen(false);
      setStockFile(null);
      setStockHeader((current) => ({ ...current, supplierInvoiceNo: '', invoiceDate: today }));
      setStockImportResult(data);
      try {
        const [purchasesResponse, medicinesResponse] = await Promise.all([
          api.get('/purchases'),
          api.get('/medicines', { params: { limit: 500 } }),
        ]);
        setList(purchasesResponse.data);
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

  const saveSupplier = async (e) => {
    e.preventDefault();
    try {
      const { data } = sup.id
        ? await api.put(`/suppliers/${sup.id}`, sup)
        : await api.post('/suppliers', sup);
      setSup(null);
      setH((x) => ({ ...x, supplierId: data.id }));
      await loadSuppliers();
    }
    catch (x) { setErr(errMsg(x)); }
  };

  const submit = async (e) => {
    e.preventDefault(); setErr('');
    try {
      await api.post('/purchases/grn', {
        ...h,
        items: items.map((i) => ({ ...i, packs: +i.packs, freePacks: +i.freePacks, rate: +i.rate, mrp: +i.mrp, mfgDate: i.mfgDate || null })),
      });
      setOpen(false); setItems([{ ...blankItem }]); load();
    } catch (x) { setErr(errMsg(x)); }
  };

  return (
    <>
      <div className="head">
        <h1>Purchases</h1>
        <div className="row">
          {isAdmin && (
            <>
              <button className="btn ghost" onClick={downloadMedicineTemplate} disabled={importing}>Download medicine template</button>
              <button className="btn ghost" onClick={() => importInput.current?.click()} disabled={importing}>
                {importing ? 'Importing...' : 'Import medicines'}
              </button>
              <input ref={importInput} type="file" accept=".xlsx,.xls" hidden onChange={importMedicineExcel} />
            </>
          )}
          {canAddMedicine && (
            <button className="btn ghost" onClick={() => navigate('/medicines', { state: { openMedicineForm: true } })}>
              Add medicine
            </button>
          )}
          {canEdit && (
            <>
              <button className="btn ghost" onClick={downloadStockTemplate}>Download stock template</button>
              <button className="btn" onClick={() => { setStockImportError(''); setStockImportResult(null); setStockImportOpen(true); }}>
                Import stock Excel
              </button>
              <button className="btn ghost" onClick={() => { setErr(''); setSup({ name: '', gstin: '', drugLicenceNo: '', email: '', phone: '', address: '' }); }}>Add supplier</button>
            </>
          )}
          {canEdit && <button className="btn" onClick={() => { setErr(''); setOpen(true); }}>Receive stock</button>}
        </div>
      </div>
      {isAdmin && <div className="import-help">Import medicines adds catalogue records only. Use Import stock Excel for supplier invoices and batch quantities; medicine names in that workbook must already exist in the catalogue.</div>}
      {importError && <div className="alert err" role="alert">{importError}</div>}
      {importResult && (
        <div className={`alert ${importResult.rejected ? 'warn' : 'ok'}`}>
          <b>Imported {importResult.imported}; rejected {importResult.rejected}.</b>
          {!!importResult.errors?.length && (
            <ul className="import-errors">{importResult.errors.map((message, index) => <li key={index}>{message}</li>)}</ul>
          )}
        </div>
      )}
      {stockImportError && !stockImportOpen && <div className="alert err" role="alert">{stockImportError}</div>}
      {stockImportResult && (
        <div className="alert ok" role="status">
          <b>Invoice {stockImportResult.supplierInvoiceNo} received from {stockImportResult.supplierName}.</b>
          <div>{stockImportResult.items?.length || 0} line items · Total {money(stockImportResult.total)}. Stock is now available to inventory and POS.</div>
        </div>
      )}
      <div className="scroll">
        <table className="tbl">
          <thead><tr><th>Received</th><th>Supplier</th><th>Supplier invoice</th><th className="num">Items</th><th className="num">Amount</th><th>Entered by</th></tr></thead>
          <tbody>
            {list.map((g) => (
              <tr key={g.id}><td>{date(g.createdAt)}</td><td>{g.supplierName}</td><td>{g.supplierInvoiceNo}</td><td className="num">{g.items.length}</td><td className="num">{money(g.total)}</td><td>{g.createdBy}</td></tr>
            ))}
          </tbody>
        </table>
        {!list.length && <Empty>No stock received yet. Use Receive stock or Import stock Excel to enter a supplier invoice.</Empty>}
      </div>

      <section className="supplier-directory">
        <h2>Suppliers</h2>
        {supplierError && <div className="alert err" role="alert">{supplierError}</div>}
        <div className="scroll">
          <table className="tbl">
            <thead><tr><th>Name</th><th>GSTIN</th><th>Drug licence no.</th><th>Email</th><th>Phone</th><th>Address</th>{canEdit && <th />}</tr></thead>
            <tbody>
              {suppliers.map((supplier) => (
                <tr key={supplier.id}>
                  <td>{supplier.name}</td>
                  <td>{supplier.gstin || '-'}</td>
                  <td>{supplier.drugLicenceNo || '-'}</td>
                  <td>{supplier.email || '-'}</td>
                  <td>{supplier.phone || '-'}</td>
                  <td>{supplier.address || '-'}</td>
                  {canEdit && <td><button className="link" onClick={() => { setErr(''); setSup({ ...supplier }); }}>Edit</button></td>}
                </tr>
              ))}
            </tbody>
          </table>
          {!supplierError && !suppliers.length && <Empty>No suppliers added yet. Use Add supplier to create one.</Empty>}
        </div>
      </section>

      {sup && (
        <Modal title={sup.id ? 'Edit supplier' : 'Add supplier'} onClose={() => setSup(null)}>
          {err && <div className="alert err">{err}</div>}
          <form className="form" onSubmit={saveSupplier}>
            <Field label="Name" full><input required value={sup.name} onChange={(e) => setSup({ ...sup, name: e.target.value })} /></Field>
            <Field label="GSTIN"><input value={sup.gstin || ''} onChange={(e) => setSup({ ...sup, gstin: e.target.value })} /></Field>
            <Field label="Drug licence no."><input value={sup.drugLicenceNo || ''} onChange={(e) => setSup({ ...sup, drugLicenceNo: e.target.value })} /></Field>
            <Field label="Email"><input type="email" value={sup.email || ''} onChange={(e) => setSup({ ...sup, email: e.target.value })} /></Field>
            <Field label="Phone"><input value={sup.phone || ''} onChange={(e) => setSup({ ...sup, phone: e.target.value })} /></Field>
            <Field label="Address" full><input value={sup.address || ''} onChange={(e) => setSup({ ...sup, address: e.target.value })} /></Field>
            <div className="full"><button className="btn">{sup.id ? 'Update supplier' : 'Save supplier'}</button></div>
          </form>
        </Modal>
      )}

      {stockImportOpen && (
        <Modal title="Import supplier stock invoice" wide onClose={() => { if (!stockImporting) setStockImportOpen(false); }}>
          {stockImportError && <div className="alert err" role="alert">{stockImportError}</div>}
          <form onSubmit={importStockExcel} className="stack">
            <div className="form purchase-invoice-fields">
              <Field label="Supplier" full><select required value={stockHeader.supplierId} onChange={(e) => setStockHeader({ ...stockHeader, supplierId: e.target.value })}><option value="">Select supplier</option>{suppliers.map((s) => <option key={s.id} value={s.id}>{s.name}{s.gstin ? ` · ${s.gstin}` : ''}</option>)}</select></Field>
              <SupplierDetails supplier={selectedStockSupplier} className="full" />
              <Field label="Supplier invoice no."><input required value={stockHeader.supplierInvoiceNo} onChange={(e) => setStockHeader({ ...stockHeader, supplierInvoiceNo: e.target.value })} /></Field>
              <Field label="Invoice date"><input type="date" required value={stockHeader.invoiceDate} onChange={(e) => setStockHeader({ ...stockHeader, invoiceDate: e.target.value })} /></Field>
            </div>
            <Field label="Stock Excel workbook" full>
              <input type="file" accept=".xlsx,.xls" required onChange={(e) => setStockFile(e.target.files?.[0] || null)} />
            </Field>
            <p className="import-help">Use one workbook per supplier invoice. Medicine names must match the active catalogue; invalid rows reject the entire invoice without changing stock.</p>
            <div className="row">
              <span className="grow" />
              <button className="btn" disabled={stockImporting || !stockFile}>
                {stockImporting ? 'Importing stock...' : 'Validate and receive stock'}
              </button>
            </div>
          </form>
        </Modal>
      )}

      {open && (
        <Modal title="Receive stock against a supplier invoice" wide onClose={() => setOpen(false)}>
          {err && <div className="alert err">{err}</div>}
          <form onSubmit={submit} className="stack">
            <div className="form purchase-invoice-fields">
              <Field label="Supplier" full><select required value={h.supplierId} onChange={(e) => setH({ ...h, supplierId: e.target.value })}><option value="">Select supplier</option>{suppliers.map((s) => <option key={s.id} value={s.id}>{s.name}{s.gstin ? ` · ${s.gstin}` : ''}</option>)}</select></Field>
              <SupplierDetails supplier={selectedReceiveSupplier} className="full" />
              <Field label="Supplier invoice no."><input required value={h.supplierInvoiceNo} onChange={(e) => setH({ ...h, supplierInvoiceNo: e.target.value })} /></Field>
              <Field label="Invoice date"><input type="date" required value={h.invoiceDate} onChange={(e) => setH({ ...h, invoiceDate: e.target.value })} /></Field>
            </div>
            <div className="scroll">
              <table className="tbl">
                <thead><tr><th>Medicine</th><th>Batch</th><th>Mfg</th><th>Expiry</th><th>Packs</th><th>Free</th><th>Rate</th><th>MRP</th><th /></tr></thead>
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
                      <td>{items.length > 1 && <button type="button" className="link" onClick={() => setItems((a) => a.filter((_, j) => j !== i))}>Remove</button>}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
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

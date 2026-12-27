import { useEffect, useRef, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import api, { errMsg } from '../api';
import { useAuth } from '../auth';
import { date, dateTime, money } from '../fmt';
import BillGrid, { BillTabs } from '../components/BillGrid';
import ManualInvoice from '../components/ManualInvoice';
import { localDateString } from '../components/invoiceLines';

// The same supplier written with other spaces, dots or capitals.
const nameKey = (name) => name.toUpperCase().replace(/[^\p{L}\p{N}]/gu, '');

/** Supplier bills kept in the database: the total purchased from each supplier, and the medicines of every invoice. */
export default function SavedBills() {
  const { hasRole } = useAuth();
  const [params, setParams] = useSearchParams();
  const chosen = params.get('id') || '';
  const supplier = params.get('supplier') || '';
  const from = params.get('from') || '';
  const to = params.get('to') || '';
  const wrongDates = !!from && !!to && from > to;
  const [choices, setChoices] = useState([]);
  const [bills, setBills] = useState([]);
  const [total, setTotal] = useState(0);
  const [sum, setSum] = useState(null);
  const [page, setPage] = useState(0);
  const [open, setOpen] = useState({});
  const [busy, setBusy] = useState(true);
  const [stock, setStock] = useState(null); // the open stock form
  const [opening, setOpening] = useState('');
  const [added, setAdded] = useState(null);
  const [err, setErr] = useState('');
  const turn = useRef(0);

  const loadChoices = () => api.get('/bill-text/bills/choices').then(({ data }) => setChoices(data)).catch(() => {});

  const load = async (at, id = '') => {
    const mine = ++turn.current;
    setBusy(true); setErr('');
    try {
      const { data } = id
        ? await api.get(`/bill-text/bills/${id}`).then((r) => ({ data: { bills: [r.data], total: 1, purchased: r.data.billTotal || 0, withoutTotal: r.data.billTotal ? 0 : 1 } }))
        : await api.get('/bill-text/bills', { params: { page: at, supplier, from: from || undefined, to: to || undefined } });
      if (mine !== turn.current) return;
      setBills((old) => (at ? [...old, ...data.bills] : data.bills));
      setTotal(data.total); setPage(at); setSum({ purchased: data.purchased, withoutTotal: data.withoutTotal });
      if (!at) setOpen(data.bills.length ? { [data.bills[0].id]: true } : {});
    } catch (e) {
      if (mine === turn.current) { setErr(errMsg(e)); if (!at) { setBills([]); setTotal(0); setSum(null); } }
    } finally {
      if (mine === turn.current) setBusy(false);
    }
  };

  useEffect(() => { loadChoices(); }, []);
  useEffect(() => { if (!wrongDates) load(0, chosen); }, [chosen, supplier, from, to]);

  /** Changes the address, so Back and refresh keep what is shown. */
  const show = (change) => {
    const next = Object.fromEntries(Object.entries({ supplier, from, to, ...change }).filter(([, v]) => v));
    setParams(next);
  };

  const openStock = async (id) => {
    setOpening(id); setErr(''); setAdded(null);
    try {
      const [draft, suppliers, meds] = await Promise.all([
        api.get(`/bill-text/bills/${id}/stock`), api.get('/suppliers', { params: { active: true } }), api.get('/medicines', { params: { limit: 500 } })]);
      setStock({ id, draft: draft.data, suppliers: suppliers.data, meds: meds.data });
    } catch (e) {
      setErr(errMsg(e));
    } finally {
      setOpening('');
    }
  };

  // straight from "Save in database"
  useEffect(() => {
    if (!chosen || params.get('stock') !== '1') return;
    setParams({ id: chosen }, { replace: true });
    openStock(chosen);
  }, []);

  const stockAdded = async (purchase) => {
    setStock(null); setAdded(purchase);
    // like every other supplier bill in this app: recorded as fully paid today
    try {
      await api.post(`/purchases/${purchase.id}/payments`, {
        amount: Math.round(Number(purchase.total) * 100) / 100, paymentDate: localDateString(new Date()), mode: 'UPI', referenceNo: '', notes: '' });
    } catch (e) {
      setErr(`The medicines were added to stock, but the payment was not recorded: ${errMsg(e)} Do not add them again.`);
    }
    load(0, chosen);
  };

  const original = async (bill) => {
    const tab = window.open('', '_blank');
    try {
      const { data } = await api.get(`/bill-text/bills/${bill.id}/file`, { responseType: 'blob' });
      const url = URL.createObjectURL(data);
      if (tab) tab.location = url; else window.location = url;
      setTimeout(() => URL.revokeObjectURL(url), 60000);
    } catch {
      tab?.close();
      setErr('The original bill could not be opened.');
    }
  };

  const remove = async (bill) => {
    if (!window.confirm(`Delete saved invoice ${bill.invoiceNo} of ${bill.supplierName}? ${bill.inStock ? 'Its medicines stay in billing stock. ' : ''}This cannot be undone.`)) return;
    try {
      await api.delete(`/bill-text/bills/${bill.id}`);
      loadChoices();
      if (chosen) show({}); else load(0);
    } catch (e) {
      setErr(errMsg(e));
    }
  };

  const suppliers = [...new Map(choices.map((c) => [nameKey(c.supplierName), c.supplierName])).values()].sort((a, b) => a.localeCompare(b));
  const filtered = !!(supplier || from || to);
  const allOpen = bills.length > 0 && bills.every((b) => open[b.id]);

  return (
    <>
      <div className="head">
        <div>
          <h1>Saved invoices</h1>
          <p className="import-help">Choose a supplier and dates to see the total purchased. Click an invoice to see its medicines.</p>
        </div>
      </div>
      <BillTabs />

      <div className="pur-filter">
        <label className="f">From date<input type="date" max={to || undefined} value={from} onChange={(e) => show({ from: e.target.value })} /></label>
        <label className="f">To date<input type="date" min={from || undefined} value={to} onChange={(e) => show({ to: e.target.value })} /></label>
        <label className="f">Supplier name
          <select value={suppliers.find((s) => nameKey(s) === nameKey(supplier)) || ''} onChange={(e) => show({ supplier: e.target.value })}>
            <option value="">All suppliers</option>
            {suppliers.map((s) => <option key={s} value={s}>{s}</option>)}
          </select>
        </label>
        <div className="pur-filter-total" aria-live="polite">
          <small>Total amount purchased</small>
          <b>{sum && !wrongDates ? money(sum.purchased) : '-'}</b>
        </div>
        {filtered && <button type="button" className="link pur-filter-clear" onClick={() => show({ supplier: '', from: '', to: '' })}>Clear filters</button>}
        {wrongDates && <p className="pur-filter-error" role="alert">From date is after To date. Please correct the dates.</p>}
        {sum?.withoutTotal > 0 && !wrongDates && (
          <p className="pur-filter-error" role="status">{sum.withoutTotal === 1 ? '1 invoice has no bill total and is' : `${sum.withoutTotal} invoices have no bill total and are`} not counted here.</p>
        )}
      </div>

      {err && <div className="alert err" role="alert">{err}</div>}
      {added && <div className="alert ok" role="status">{added.items.length} medicines of invoice {added.supplierInvoiceNo} are now in billing stock. <Link to="/pos">Open Generate Medical Bills</Link></div>}
      {stock && <ManualInvoice key={stock.id} saved={stock} suppliers={stock.suppliers} meds={stock.meds} onClose={() => setStock(null)} onSaved={stockAdded} />}
      {busy && bills.length === 0 && <div className="alert ok" role="status">Loading…</div>}
      {!busy && !err && bills.length === 0 && (
        <div className="alert warn">{filtered ? 'No saved invoice for this supplier and these dates.' : 'No invoice is saved yet. Upload a bill and press “Save in database”.'}</div>
      )}

      {bills.length > 0 && (
        <div className="scan-row-head bill-count">
          <span>{total} {total === 1 ? 'invoice' : 'invoices'}</span>
          {chosen && <button type="button" className="btn ghost sm" onClick={() => show({})}>Show all invoices</button>}
          {bills.length > 1 && <button type="button" className="btn ghost sm" onClick={() => setOpen(allOpen ? {} : Object.fromEntries(bills.map((b) => [b.id, true])))}>{allOpen ? 'Close all' : 'Show all medicines'}</button>}
        </div>
      )}

      {bills.map((b) => (
        <section className="scan-card bill-saved" key={b.id}>
          <button type="button" className="bill-title" aria-expanded={!!open[b.id]} onClick={() => setOpen({ ...open, [b.id]: !open[b.id] })}>
            <span className="bill-arrow" aria-hidden="true">{open[b.id] ? '▾' : '▸'}</span>
            <span><small>Invoice</small><b>{b.invoiceNo}</b></span>
            <span className="wide"><small>Supplier</small><b>{b.supplierName}</b></span>
            <span><small>Billing</small>{b.inStock ? <span className="bill-check ok">In stock</span> : <span className="bill-check edited">Not added</span>}</span>
            <span><small>Date</small>{b.invoiceDate ? date(b.invoiceDate) : '-'}</span>
            <span><small>Medicines</small>{b.medicines}</span>
            <span><small>Bill total</small>{b.billTotal ? money(b.billTotal) : '-'}</span>
          </button>
          {open[b.id] && (
            <div className="bill-open">
              {b.tables.map((t, n) => <BillGrid key={n} table={t} />)}
              {b.tables.length === 0 && <p className="bill-note">No medicine table was read from this bill. Open the original to see it.</p>}
              <div className="scan-row-head">
                <small>Saved {dateTime(b.createdAt)} by {b.createdBy}</small>
                <span className="bill-buttons">
                  {!b.inStock && <button type="button" className="btn sm" disabled={!!opening} onClick={() => openStock(b.id)}>{opening === b.id ? 'Opening…' : 'Add to billing stock'}</button>}
                  <button type="button" className="btn ghost sm" onClick={() => original(b)}>Open original bill</button>
                  {hasRole('ADMIN', 'MANAGER') && <button type="button" className="btn ghost sm" onClick={() => remove(b)}>Delete</button>}
                </span>
              </div>
            </div>
          )}
        </section>
      ))}
      {bills.length < total && <button type="button" className="btn ghost" disabled={busy} onClick={() => load(page + 1)}>Show more invoices</button>}
    </>
  );
}

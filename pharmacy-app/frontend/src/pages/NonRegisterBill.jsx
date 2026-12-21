import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import api, { errMsg } from '../api';
import { useAuth } from '../auth';
import { money } from '../fmt';
import Invoice from '../components/Invoice';
import { Modal } from '../components/ui';

/*
 * Generate Non-Registered Bill
 * Bills items that are NOT in the medicine/product catalogue. The cashier types each item in.
 * Items are saved only on the invoice (itemSource = MANUAL): they are never added to the catalogue
 * and never change stock. The bill goes through the normal POST /sales billing workflow.
 */

export const ITEM_TYPES = [
  { value: 'MEDICINE', label: 'Medicine' },
  { value: 'GENERAL_PRODUCT', label: 'General product' },
];
export const UNITS = ['Piece', 'Strip', 'Tablet', 'Capsule', 'Bottle', 'Box', 'Pack', 'Tube', 'Sachet', 'Vial', 'Pair', 'Kit'];
export const GST_RATES = [0, 5, 12, 18, 28, 40];
const PAYMENT_MODES = [
  { value: 'CASH', label: 'Cash' },
  { value: 'UPI', label: 'UPI' },
  { value: 'CARD', label: 'Card' },
  { value: 'OTHER', label: 'Others' },
];

const EMPTY_ITEM = {
  name: '', itemType: 'MEDICINE', qty: '1', unit: 'Strip', unitPrice: '', discountPercent: '0',
  gstPercent: '5', priceIncludesGst: true, expiryDate: '', remarks: '',
};

const round2 = (value) => Math.round((Number(value) + Number.EPSILON) * 100) / 100;
const todayIso = () => {
  const d = new Date();
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
};
const newKey = () => `m-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 8)}`;

/**
 * Same arithmetic as the server (SalesService.buildManualLine), so the screen shows exactly what is billed.
 * Price excluding GST: taxable = subtotal - discount, GST added on top.
 * Price including GST (MRP): total = subtotal - discount, GST is the part inside it.
 */
export function calcManualItem(item) {
  const qty = Math.max(0, Math.floor(Number(item.qty) || 0));
  const price = round2(Number(item.unitPrice) || 0);
  const discountPercent = Number(item.discountPercent) || 0;
  const rate = Number(item.gstPercent) || 0;
  const subtotal = round2(price * qty);
  const discount = round2(subtotal * discountPercent / 100);
  const afterDiscount = round2(subtotal - discount);
  let taxable;
  let gst;
  let total;
  if (item.priceIncludesGst) {
    total = afterDiscount;
    taxable = round2(total * 100 / (100 + rate));
    gst = round2(total - taxable);
  } else {
    taxable = afterDiscount;
    gst = round2(taxable * rate / 100);
    total = round2(taxable + gst);
  }
  return { qty, price, subtotal, discount, taxable, gst, total };
}

/** Returns { field: message } for everything wrong with the item. Empty object = valid. */
export function validateManualItem(item, discountLimit) {
  const errors = {};
  const name = String(item.name || '').trim();
  if (!name) errors.name = 'Enter the item name.';
  else if (name.length > 150) errors.name = 'Keep the name under 150 characters.';
  if (!ITEM_TYPES.some((t) => t.value === item.itemType)) errors.itemType = 'Choose Medicine or General product.';
  const qty = Number(item.qty);
  if (!String(item.qty).trim() || !Number.isInteger(qty) || qty < 1) errors.qty = 'Quantity must be a whole number, 1 or more.';
  else if (qty > 100000) errors.qty = 'Quantity is too large.';
  if (!String(item.unit || '').trim()) errors.unit = 'Choose a unit.';
  const price = Number(item.unitPrice);
  if (!String(item.unitPrice).trim() || Number.isNaN(price) || price <= 0) errors.unitPrice = 'Enter a price more than zero.';
  else if (price > 1000000) errors.unitPrice = 'Price is too large.';
  else if (!/^\d+(\.\d{1,2})?$/.test(String(item.unitPrice).trim())) errors.unitPrice = 'Use at most 2 decimal places.';
  const discount = String(item.discountPercent).trim() === '' ? 0 : Number(item.discountPercent);
  if (Number.isNaN(discount) || discount < 0 || discount > 100) errors.discountPercent = 'Discount must be between 0 and 100%.';
  else if (discountLimit != null && discount > discountLimit) errors.discountPercent = `Your discount limit is ${discountLimit}%.`;
  if (!GST_RATES.includes(Number(item.gstPercent))) errors.gstPercent = 'Choose a GST rate.';
  if (item.expiryDate && item.expiryDate < todayIso()) errors.expiryDate = 'This item has expired and cannot be sold.';
  if (String(item.remarks || '').length > 300) errors.remarks = 'Keep remarks under 300 characters.';
  return errors;
}

const toRequestItem = (item) => ({
  name: item.name.trim(),
  itemType: item.itemType,
  qty: Number(item.qty),
  unit: item.unit.trim(),
  unitPrice: Number(item.unitPrice),
  discountPercent: Number(item.discountPercent) || 0,
  gstPercent: Number(item.gstPercent),
  priceIncludesGst: Boolean(item.priceIncludesGst),
  expiryDate: item.expiryDate || null,
  remarks: item.remarks.trim() || null,
});

function readSaved(key) {
  try { return JSON.parse(localStorage.getItem(key) || 'null') || {}; } catch { return {}; }
}

function ManualItemModal({ initial, editing, discountLimit, onSave, onClose }) {
  const [item, setItem] = useState({ ...EMPTY_ITEM, ...initial });
  const [touched, setTouched] = useState({});
  const [submitted, setSubmitted] = useState(false);
  const nameRef = useRef(null);
  useEffect(() => { nameRef.current?.focus(); }, []);

  const errors = validateManualItem(item, discountLimit);
  const calc = calcManualItem(item);
  const show = (field) => (submitted || touched[field]) && errors[field];
  const set = (field) => (e) => {
    const value = e.target.type === 'checkbox' ? e.target.checked : e.target.value;
    setItem((current) => ({ ...current, [field]: value }));
  };
  const blur = (field) => () => setTouched((t) => ({ ...t, [field]: true }));

  const save = (addAnother) => {
    setSubmitted(true);
    if (Object.keys(errors).length) return;
    onSave(item, addAnother);
    if (addAnother) {
      setItem({ ...EMPTY_ITEM, itemType: item.itemType, gstPercent: item.gstPercent, priceIncludesGst: item.priceIncludesGst });
      setTouched({});
      setSubmitted(false);
      nameRef.current?.focus();
    }
  };

  const fieldClass = (field) => `f${show(field) ? ' nrb-invalid' : ''}`;
  const Err = ({ field }) => (show(field) ? <small className="nrb-error" role="alert">{errors[field]}</small> : null);

  return (
    <Modal title={editing ? 'Edit manual item' : 'Add Medicines Manually'} onClose={onClose} wide>
      <form className="nrb-form" noValidate onSubmit={(e) => { e.preventDefault(); save(false); }}>
        <p className="nrb-note">
          For a medicine or product that is not in the catalogue. It is billed on this invoice only —
          it is not added to the catalogue and does not change stock.
        </p>

        <div className="nrb-grid">
          <label className={`${fieldClass('name')} nrb-span2`}>Item name *
            <input ref={nameRef} maxLength={150} placeholder="e.g. Dolo 650 / Hand sanitiser 500 ml"
              value={item.name} onChange={set('name')} onBlur={blur('name')} aria-invalid={Boolean(show('name'))} />
            <Err field="name" />
          </label>
          <div className={fieldClass('itemType')}>
            <span>Item type *</span>
            <div className="nrb-segment" role="radiogroup" aria-label="Item type">
              {ITEM_TYPES.map((t) => (
                <button type="button" key={t.value} role="radio" aria-checked={item.itemType === t.value}
                  className={item.itemType === t.value ? 'on' : ''}
                  onClick={() => setItem((c) => ({ ...c, itemType: t.value }))}>{t.label}</button>
              ))}
            </div>
            <Err field="itemType" />
          </div>

          <label className={fieldClass('qty')}>Quantity *
            <input type="number" inputMode="numeric" min="1" step="1" value={item.qty}
              onChange={set('qty')} onBlur={blur('qty')} aria-invalid={Boolean(show('qty'))} />
            <Err field="qty" />
          </label>
          <label className={fieldClass('unit')}>Unit *
            <select value={item.unit} onChange={set('unit')} onBlur={blur('unit')}>
              {UNITS.map((u) => <option key={u} value={u}>{u}</option>)}
            </select>
            <Err field="unit" />
          </label>
          <label className={fieldClass('unitPrice')}>Price per unit (₹) *
            <input type="number" inputMode="decimal" min="0.01" step="0.01" placeholder="0.00" value={item.unitPrice}
              onChange={set('unitPrice')} onBlur={blur('unitPrice')} aria-invalid={Boolean(show('unitPrice'))} />
            <Err field="unitPrice" />
          </label>

          <label className={fieldClass('discountPercent')}>Discount (%)
            <input type="number" inputMode="decimal" min="0" max={discountLimit ?? 100} step="0.01" value={item.discountPercent}
              onChange={set('discountPercent')} onBlur={blur('discountPercent')} aria-invalid={Boolean(show('discountPercent'))} />
            {show('discountPercent') ? <Err field="discountPercent" /> : discountLimit != null && <small className="nrb-hint">Your limit: {discountLimit}%</small>}
          </label>
          <label className={fieldClass('gstPercent')}>GST % *
            <select value={item.gstPercent} onChange={set('gstPercent')}>
              {GST_RATES.map((r) => <option key={r} value={String(r)}>{r}%</option>)}
            </select>
            <Err field="gstPercent" />
          </label>

          <label className="checkout-checkbox nrb-gst-incl">
            <input type="checkbox" checked={item.priceIncludesGst} onChange={set('priceIncludesGst')} />
            <span>
              <strong>Price includes GST (MRP)</strong>
              <small>{item.priceIncludesGst
                ? 'The price already contains GST; GST is shown inside the total.'
                : 'GST will be added on top of the price.'}</small>
            </span>
          </label>

          <label className={fieldClass('expiryDate')}>Expiry date (optional)
            <input type="date" min={todayIso()} value={item.expiryDate} onChange={set('expiryDate')} onBlur={blur('expiryDate')}
              aria-invalid={Boolean(show('expiryDate'))} />
            <Err field="expiryDate" />
          </label>
          <label className={`${fieldClass('remarks')} nrb-span2`}>Remarks (optional)
            <input maxLength={300} placeholder="e.g. brought on request" value={item.remarks} onChange={set('remarks')} onBlur={blur('remarks')} />
            <Err field="remarks" />
          </label>
        </div>

        <div className="nrb-calc" aria-live="polite">
          <div><span>Subtotal</span><b>{money(calc.subtotal)}</b></div>
          <div><span>Discount</span><b>−{money(calc.discount)}</b></div>
          <div><span>Taxable</span><b>{money(calc.taxable)}</b></div>
          <div><span>GST ({Number(item.gstPercent) || 0}%)</span><b>{item.priceIncludesGst ? '' : '+'}{money(calc.gst)}</b></div>
          <div className="nrb-calc-total"><span>Total amount</span><strong>{money(calc.total)}</strong></div>
        </div>

        <div className="nrb-actions">
          <button type="button" className="btn ghost" onClick={onClose}>Cancel</button>
          {!editing && <button type="button" className="btn ghost" onClick={() => save(true)}>Add another Item</button>}
          <button type="submit" className="btn">{editing ? 'Update item' : 'Add to cart'}</button>
        </div>
      </form>
    </Modal>
  );
}

export default function NonRegisterBill() {
  const { hasRole, user } = useAuth();
  const isAdmin = hasRole('ADMIN');
  const isPharmacist = hasRole('PHARMACIST');
  const branch = isAdmin ? localStorage.getItem('selectedBranchId') || user?.branchId || '' : user?.branchId || '';
  const storeKey = `nonRegisterBill:${user?.username || 'user'}:${branch}`;
  const saved = useRef(null);
  if (saved.current === null) saved.current = readSaved(storeKey);
  const sv = saved.current;

  const [cart, setCart] = useState(Array.isArray(sv.cart) ? sv.cart : []);
  const [cust, setCust] = useState({ phone: '', name: '', doctor: '', address: '', ...(sv.cust || {}) });
  const [pay, setPay] = useState(['CASH', 'UPI', 'CARD', 'OTHER'].includes(sv.pay) ? sv.pay : 'CASH');
  const [inter, setInter] = useState(Boolean(sv.inter));
  const [modal, setModal] = useState(null); // null | { key?: string }
  const [discountSettings, setDiscountSettings] = useState(null);
  const [err, setErr] = useState('');
  const [busy, setBusy] = useState(false);
  const [invoice, setInvoice] = useState(null);

  useEffect(() => {
    try { localStorage.setItem(storeKey, JSON.stringify({ cart, cust, pay, inter })); } catch { /* storage full or blocked */ }
  }, [storeKey, cart, cust, pay, inter]);

  useEffect(() => {
    api.get('/settings/discount-limit').then(({ data }) => setDiscountSettings(data)).catch(() => setDiscountSettings(null));
  }, []);

  // Same limits as the catalogue billing screen.
  const discountLimit = isAdmin
    ? discountSettings?.adminDiscountPercent ?? 50
    : isPharmacist
      ? discountSettings?.pharmacistDiscountPercent ?? 50
      : discountSettings?.staffDiscountPercent ?? 30;

  const lines = useMemo(() => cart.map((item) => ({ item, calc: calcManualItem(item) })), [cart]);
  const totals = useMemo(() => lines.reduce((t, { calc }) => ({
    subtotal: round2(t.subtotal + calc.subtotal),
    discount: round2(t.discount + calc.discount),
    taxable: round2(t.taxable + calc.taxable),
    gst: round2(t.gst + calc.gst),
    total: round2(t.total + calc.total),
  }), { subtotal: 0, discount: 0, taxable: 0, gst: 0, total: 0 }), [lines]);
  const invalidLines = cart.filter((item) => Object.keys(validateManualItem(item, discountLimit)).length > 0);
  const phoneOk = /^\d{10}$/.test(cust.phone);

  const saveItem = useCallback((item, keepOpen) => {
    setErr('');
    setCart((current) => {
      if (modal?.key) return current.map((c) => (c.key === modal.key ? { ...item, key: modal.key } : c));
      return [...current, { ...item, key: newKey() }];
    });
    if (!keepOpen) setModal(null);
  }, [modal]);

  const patchQty = (key, value) => {
    const digits = String(value).replace(/\D/g, '').slice(0, 6);
    setCart((current) => current.map((c) => (c.key === key ? { ...c, qty: digits } : c)));
  };
  const remove = (key) => setCart((current) => current.filter((c) => c.key !== key));

  const reset = () => {
    setCart([]);
    setCust({ phone: '', name: '', doctor: '', address: '' });
    setPay('CASH');
    setInter(false);
    setErr('');
  };

  const submit = async () => {
    setErr('');
    if (!cart.length) { setErr('Add at least one item.'); return; }
    if (invalidLines.length) { setErr(`Fix ${invalidLines.length === 1 ? 'the highlighted item' : 'the highlighted items'} before generating the bill.`); return; }
    if (!phoneOk) { setErr('Enter the customer\'s 10-digit mobile number.'); return; }
    setBusy(true);
    try {
      const { data } = await api.post('/sales', {
        customerName: cust.name.trim() || null,
        customerPhone: cust.phone,
        doctorName: cust.doctor.trim() || null,
        customerAddress: (cust.address || '').trim() || null,
        interState: inter,
        paymentMode: pay,
        items: [],
        manualItems: cart.map(toRequestItem),
      });
      setInvoice(data);
      reset();
    } catch (e) {
      setErr(errMsg(e));
    } finally {
      setBusy(false);
    }
  };

  const editingItem = modal?.key ? cart.find((c) => c.key === modal.key) : null;

  return (
    <>
      {err && <div className="alert err" role="alert">{err}</div>}
      <div className="pos">
        <div className="nrb-main">
          <div className="panel nrb-head">
            <div>
              <h2>Non-registered Bill</h2>
              <p>Bill medicines or products that are not in the catalogue. Items stay on this invoice only — the catalogue and stock are not changed.</p>
            </div>
            <button className="btn" onClick={() => setModal({})}>+ Add Medicines Manually</button>
          </div>

          <div className="scroll">
            <table className="tbl nrb-cart">
              <thead>
                <tr>
                  <th>Item</th><th>Qty</th><th className="num">Price/unit</th><th className="num">Discount</th>
                  <th className="num">GST</th><th className="num">Total</th><th />
                </tr>
              </thead>
              <tbody>
                {lines.map(({ item, calc }) => {
                  const bad = Object.keys(validateManualItem(item, discountLimit)).length > 0;
                  return (
                    <tr key={item.key} className={bad ? 'nrb-bad-row' : ''}>
                      <td>
                        <b>{item.name}</b>{' '}
                        <span className="nrb-tag">{item.itemType === 'GENERAL_PRODUCT' ? 'General product' : 'Medicine'}</span>
                        <br />
                        <small style={{ color: 'var(--muted)' }}>
                          {[item.expiryDate && `Exp ${item.expiryDate}`, item.remarks]
                            .filter(Boolean).join(' · ') || 'Manual item'}
                        </small>
                        {bad && <div className="nrb-error">Needs a fix — click Edit.</div>}
                      </td>
                      <td>
                        <div className="nrb-qty">
                          <button type="button" className="btn ghost sm" aria-label={`Less ${item.name}`}
                            disabled={Number(item.qty) <= 1} onClick={() => patchQty(item.key, Math.max(1, Number(item.qty) - 1))}>−</button>
                          <input className="qty" inputMode="numeric" aria-label={`Quantity of ${item.name}`} value={item.qty}
                            onChange={(e) => patchQty(item.key, e.target.value)}
                            onBlur={() => { if (!Number(item.qty)) patchQty(item.key, 1); }} />
                          <button type="button" className="btn ghost sm" aria-label={`More ${item.name}`}
                            onClick={() => patchQty(item.key, Number(item.qty || 0) + 1)}>+</button>
                        </div>
                        <small style={{ color: 'var(--muted)' }}>{item.unit}</small>
                      </td>
                      <td className="num">{money(calc.price)}<br /><small style={{ color: 'var(--muted)' }}>{item.priceIncludesGst ? 'incl. GST' : 'excl. GST'}</small></td>
                      <td className="num">{calc.discount > 0 ? <>{money(calc.discount)}<br /><small style={{ color: 'var(--muted)' }}>{Number(item.discountPercent)}%</small></> : '—'}</td>
                      <td className="num">{money(calc.gst)}<br /><small style={{ color: 'var(--muted)' }}>{Number(item.gstPercent)}%</small></td>
                      <td className="num"><b>{money(calc.total)}</b></td>
                      <td className="nrb-row-actions">
                        <button className="link" onClick={() => setModal({ key: item.key })}>Edit</button>
                        <button className="link" onClick={() => remove(item.key)}>Remove</button>
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
            {!cart.length && (
              <div className="empty">
                No items yet. Click <b>Add Medicines Manually</b> to type in a medicine or product that is not in the catalogue.
              </div>
            )}
          </div>
        </div>

        <aside className="panel stack checkout-panel" aria-label="Customer and payment">
          <div className="checkout-heading">
            <span className="checkout-heading-mark" aria-hidden="true">NR</span>
            <div>
              <h2>Customer &amp; Payment</h2>
            </div>
          </div>

          <section className="checkout-section">
            <div className="checkout-section-heading">
              <span className="checkout-step">01</span>
              <div><h3>Customer details</h3><p>Mobile number is required; the rest is optional</p></div>
            </div>
            <label className="f">Mobile number *
              <span style={{ display: 'flex', alignItems: 'stretch' }}>
                <span className="nrb-prefix">+91</span>
                <input required type="tel" inputMode="numeric" maxLength={14} placeholder="10-digit mobile number" value={cust.phone}
                  style={{ borderRadius: '0 8px 8px 0', flex: 1, minWidth: 0 }}
                  onChange={(e) => {
                    let phone = e.target.value.replace(/\D/g, '');
                    if (phone.length > 10 && phone.startsWith('91')) phone = phone.slice(2);
                    if (phone.length > 10 && phone.startsWith('0')) phone = phone.slice(1);
                    setCust({ ...cust, phone: phone.slice(0, 10) });
                  }} />
              </span>
              {cust.phone && !phoneOk && <small className="nrb-error">Enter all 10 digits.</small>}
            </label>
            <div className="checkout-fields">
              <label className="f">Customer name
                <input maxLength={120} placeholder="Optional" value={cust.name} onChange={(e) => setCust({ ...cust, name: e.target.value })} />
              </label>
              <label className="f">Doctor name
                <input maxLength={120} placeholder="Optional" value={cust.doctor} onChange={(e) => setCust({ ...cust, doctor: e.target.value })} />
              </label>
            </div>
            <label className="f">Customer address
              <textarea rows={2} maxLength={500} placeholder="Optional" value={cust.address || ''}
                onChange={(e) => setCust({ ...cust, address: e.target.value })} />
            </label>
          </section>

          <section className="checkout-section">
            <div className="checkout-section-heading">
              <span className="checkout-step">02</span>
              <div><h3>Payment</h3><p>Choose how the customer pays</p></div>
            </div>
            <label className="f">Payment method
              <select value={pay} onChange={(e) => setPay(e.target.value)} aria-label="Payment method">
                {PAYMENT_MODES.map((m) => <option key={m.value} value={m.value}>{m.label}</option>)}
              </select>
            </label>
            <label className="checkout-checkbox">
              <input type="checkbox" checked={inter} onChange={(e) => setInter(e.target.checked)} />
              <span>
                <strong>Inter-state sale</strong>
                <small>{inter ? 'IGST will appear on this bill.' : 'Local sale · CGST + SGST will appear on this bill.'}</small>
              </span>
            </label>
          </section>

          <div className="nrb-summary">
            <div><span>Subtotal</span><b>{money(totals.subtotal)}</b></div>
            {totals.discount > 0 && <div><span>Discount</span><b>−{money(totals.discount)}</b></div>}
            <div><span>Taxable amount</span><b>{money(totals.taxable)}</b></div>
            {inter
              ? <div><span>IGST</span><b>{money(totals.gst)}</b></div>
              : <>
                <div><span>CGST</span><b>{money(round2(totals.gst / 2))}</b></div>
                <div><span>SGST</span><b>{money(round2(totals.gst - round2(totals.gst / 2)))}</b></div>
              </>}
          </div>
          <div className="checkout-total">
            <span>Bill total<small>{cart.length} {cart.length === 1 ? 'item' : 'items'} · {PAYMENT_MODES.find((m) => m.value === pay)?.label || 'Cash'}</small></span>
            <strong>{money(totals.total)}</strong>
          </div>
          <p className="checkout-help">Discount limit for your role: {discountLimit}%</p>
          <button className="btn checkout-submit" disabled={!cart.length || busy || invalidLines.length > 0 || !phoneOk} onClick={submit}>
            {busy ? 'Generating bill...' : 'Generate bill'}
          </button>
          {cart.length > 0 && (
            <button className="btn ghost checkout-submit" disabled={busy}
              onClick={() => { if (window.confirm('Clear all items and customer details from this bill?')) reset(); }}>
              Clear bill
            </button>
          )}
        </aside>
      </div>

      {modal && (
        <ManualItemModal
          key={modal.key || 'new'}
          initial={editingItem || {}}
          editing={Boolean(editingItem)}
          discountLimit={discountLimit}
          onSave={saveItem}
          onClose={() => setModal(null)}
        />
      )}
      {invoice && <Invoice sale={invoice} onClose={() => setInvoice(null)} />}
    </>
  );
}

import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import api, { errMsg } from '../api';
import { useAuth } from '../auth';
import { RESTRICTED } from '../config';
import { money } from '../fmt';
import Invoice from '../components/Invoice';
import { ExpiryChip, ScheduleBadge } from '../components/ui';

const normalizeMobileForLookup = (phone) => {
  let digits = phone.replace(/\D/g, '');
  if (digits.length === 12 && digits.startsWith('91')) digits = digits.slice(2);
  if (digits.length === 11 && digits.startsWith('0')) digits = digits.slice(1);
  return digits.length === 10 ? digits : '';
};
const EMPTY_CUSTOMER = { patientRegNo: '', name: '', phone: '', address: '' };

const roundHalfUp = (value, places) => {
  const scale = 10 ** places;
  return Math.floor(value * scale + 0.5 + Number.EPSILON * scale) / scale;
};

const supportsLooseUnitSale = (dosageForm) => {
  const form = String(dosageForm || '').toLowerCase();
  return form.includes('tablet') || form.includes('capsule');
};

const isBottleForm = (dosageForm) => /(syrup|sysroup|syroup|suspension|solution|liquid|drop|elixir|bottle)/i.test(dosageForm || '');
const packageLabel = (dosageForm) => isBottleForm(dosageForm) ? 'Bottle' : 'Pack';
const looseUnitLabel = (dosageForm) => String(dosageForm || '').toLowerCase().includes('capsule') ? 'capsule' : 'tablet';
const packageDescription = (item) => {
  const contents = isBottleForm(item.dosageForm)
    ? Number(item.unitsPerPack) > 1 ? `${item.unitsPerPack} ml` : ''
    : `${item.unitsPerPack} units`;
  return `${packageLabel(item.dosageForm)} (${contents ? `${contents} · ` : ''}${money(item.mrp)})`;
};
const stockDescription = (item) => {
  const packSize = Math.max(1, Number(item.unitsPerPack));
  if (supportsLooseUnitSale(item.dosageForm)) {
    const unit = looseUnitLabel(item.dosageForm);
    return `${packSize} ${unit}s per pack, ${item.stock} ${unit}s available`;
  }
  if (isBottleForm(item.dosageForm)) {
    const volume = packSize > 1 ? `${packSize} ml per bottle, ` : '';
    const count = Math.floor(item.stock / packSize);
    return `${volume}${count} ${count === 1 ? 'bottle' : 'bottles'} available`;
  }
  return `${Math.floor(item.stock / packSize)} packs available`;
};
const searchStockDescription = (item) => {
  if (supportsLooseUnitSale(item.dosageForm)) {
    return `${item.stock} ${looseUnitLabel(item.dosageForm)}s | ${money(item.mrp)}/pack`;
  }
  const count = Math.floor(item.stock / Math.max(1, Number(item.unitsPerPack)));
  const label = packageLabel(item.dosageForm).toLowerCase();
  return `${count} ${label}${count === 1 ? '' : 's'} | ${money(item.mrp)}/${label}`;
};

export default function Pos() {
  const { hasRole } = useAuth();
  const isAdmin = hasRole('ADMIN');
  const isPharmacist = hasRole('PHARMACIST');
  const canAddMedicine = hasRole('ADMIN', 'MANAGER', 'PHARMACIST');
  const canReceiveStock = hasRole('ADMIN', 'MANAGER', 'STOREKEEPER');
  const [q, setQ] = useState('');
  const [patientGroup, setPatientGroup] = useState('');
  const [patientType, setPatientType] = useState('');
  const [patientAge, setPatientAge] = useState('');
  const [hits, setHits] = useState([]);
  const [cart, setCart] = useState([]);
  const [cust, setCust] = useState(EMPTY_CUSTOMER);
  const [patientLookup, setPatientLookup] = useState({ status: 'idle', message: '' });
  const [doc, setDoc] = useState({ name: '', regNo: '' });
  const [pay, setPay] = useState('CASH');
  const [inter, setInter] = useState(false);
  const [err, setErr] = useState('');
  const [busy, setBusy] = useState(false);
  const [invoice, setInvoice] = useState(null);
  const [discountSettings, setDiscountSettings] = useState(null);
  const [discountSettingsError, setDiscountSettingsError] = useState('');
  const searchRef = useRef();
  const patientLookupSeq = useRef(0);
  const medicineLookupSeq = useRef(0);

  const loadDiscountSettings = useCallback(async () => {
    try {
      const { data } = await api.get('/settings/discount-limit');
      setDiscountSettings(data);
      setDiscountSettingsError('');
    } catch (e) {
      setDiscountSettingsError(errMsg(e));
    }
  }, []);

  useEffect(() => {
    loadDiscountSettings();
    const interval = window.setInterval(loadDiscountSettings, 30000);
    return () => window.clearInterval(interval);
  }, [loadDiscountSettings]);

  useEffect(() => {
    const query = q.trim();
    const sequence = ++medicineLookupSeq.current;
    const t = setTimeout(() => api.get('/sales/lookup', { params: { q: query, patientGroup: patientGroup || undefined } })
      .then((r) => { if (sequence === medicineLookupSeq.current) setHits(r.data); })
      .catch(() => { if (sequence === medicineLookupSeq.current) setHits([]); }), query ? 200 : 0);
    return () => {
      clearTimeout(t);
      if (sequence === medicineLookupSeq.current) medicineLookupSeq.current += 1;
    };
  }, [q, patientGroup]);

  useEffect(() => {
    const normalizedPhone = normalizeMobileForLookup(cust.phone);
    if (!normalizedPhone) {
      setPatientLookup({ status: 'idle', message: '' });
      return;
    }

    const sequence = ++patientLookupSeq.current;
    setPatientLookup({ status: 'searching', message: 'Searching registered patients...' });
    const timeout = setTimeout(() => {
      api.get('/patients/lookup', { params: { phone: cust.phone } })
        .then(({ data }) => {
          if (sequence !== patientLookupSeq.current) return;
          if (data.registered) {
            setCust((current) => normalizeMobileForLookup(current.phone) === normalizedPhone
              ? { ...current, patientRegNo: data.patientRegNo, name: data.name, address: data.address || '' }
              : current);
            setPatientType(data.patientType || '');
            setPatientAge(data.patientAge == null ? '' : String(data.patientAge));
            setPatientLookup({ status: 'registered', message: `Registered patient found: ${data.patientRegNo}` });
          } else {
            setCust((current) => normalizeMobileForLookup(current.phone) === normalizedPhone
              ? {
                ...current,
                patientRegNo: '',
                name: current.patientRegNo ? '' : current.name,
                address: current.patientRegNo ? '' : current.address,
              }
              : current);
            setPatientType('');
            setPatientAge('');
            setPatientLookup({ status: 'new', message: 'No registered patient found.' });
          }
        })
        .catch((e) => {
          if (sequence === patientLookupSeq.current)
            setPatientLookup({ status: 'error', message: errMsg(e) });
        });
    }, 300);
    return () => {
      clearTimeout(timeout);
      if (sequence === patientLookupSeq.current) patientLookupSeq.current += 1;
    };
  }, [cust.phone]);

  const needsRx = cart.some((i) => RESTRICTED.includes(i.schedule));
  const canRx = hasRole('PHARMACIST');
  const lineAmt = (i) => {
    const unitPrice = roundHalfUp(Number(i.mrp) / Number(i.unitsPerPack), 6);
    const units = Number(i.qty) * (i.saleUnit === 'PACK' ? Number(i.unitsPerPack) : 1);
    const gross = unitPrice * units;
    const discount = Number(i.discountAmountPerPack) * units / Number(i.unitsPerPack);
    return roundHalfUp(gross - discount, 2);
  };
  const est = useMemo(() => roundHalfUp(cart.reduce((s, i) => s + lineAmt(i), 0), 2), [cart]);
  const cartItems = useMemo(() => cart.map((i) => ({
    medicineId: i.medicineId,
    qty: Number(i.qty) * (i.saleUnit === 'PACK' ? Number(i.unitsPerPack) : 1),
    discountAmountPerPack: Number(i.discountAmountPerPack) || 0,
  })).sort((a, b) => a.medicineId.localeCompare(b.medicineId)), [cart]);
  const discountLimit = isAdmin
    ? discountSettings?.adminDiscountPercent ?? 50
    : isPharmacist
      ? discountSettings?.pharmacistDiscountPercent ?? 50
      : discountSettings?.staffDiscountPercent ?? 30;
  const exceedsDiscountLimit = cart.some((i) =>
    roundHalfUp(Number(i.discountAmountPerPack) * 100 / Number(i.mrp), 6) > discountLimit);
  const hasUnappliedDiscount = cart.some((i) => {
    const value = String(i.discountDraft).trim();
    const draftPercent = value === '' ? Number.NaN : Number(value);
    return !Number.isFinite(draftPercent) || draftPercent !== (i.appliedDiscountPercent ?? 0);
  });

  const add = (m) => {
    if (m.stock <= 0) return;
    setCart((c) => {
      const i = c.findIndex((x) => x.medicineId === m.medicineId);
      if (i >= 0) {
        const n = [...c];
        const maxQty = n[i].saleUnit === 'PACK' ? Math.floor(m.stock / m.unitsPerPack) : m.stock;
        n[i] = { ...n[i], qty: Math.min(n[i].qty + 1, maxQty) };
        return n;
      }
      return [...c, {
        ...m, qty: 1, saleUnit: supportsLooseUnitSale(m.dosageForm) && m.stock < m.unitsPerPack ? 'UNIT' : 'PACK',
        discountAmountPerPack: 0, discountDraft: '0', appliedDiscountPercent: null,
      }];
    });
    setQ('');
    searchRef.current?.focus();
  };
  const patch = (id, p) => setCart((c) => c.map((i) => (i.medicineId === id ? { ...i, ...p } : i)));
  const remove = (id) => setCart((c) => c.filter((i) => i.medicineId !== id));
  const discountButtonLabel = (item) => {
    const wasApplied = item.appliedDiscountPercent !== null;
    const value = String(item.discountDraft).trim();
    const isApplied = value !== '' && Number(value) === (item.appliedDiscountPercent ?? 0);
    return isApplied && wasApplied ? 'Applied' : wasApplied ? 'Apply again' : 'Apply';
  };
  const applyDiscount = (item) => {
    const value = String(item.discountDraft).trim();
    const discountPercent = Number(value);
    if (!value || !Number.isFinite(discountPercent) || discountPercent < 0 || discountPercent > 100) {
      setErr('Enter a discount percentage between 0% and 100%.');
      return;
    }
    if (discountPercent > discountLimit) {
      const maxAmount = roundHalfUp(Number(item.mrp) * discountLimit / 100, 2);
      setErr(`Discount cannot exceed ${discountLimit}% (${money(maxAmount)} per pack).`);
      return;
    }
    const discountAmountPerPack = Math.floor((Number(item.mrp) * discountPercent / 100) * 100 + 1e-8) / 100;
    patch(item.medicineId, { discountAmountPerPack, appliedDiscountPercent: discountPercent });
    setErr('');
  };

  const checkoutPayload = () => ({
    customerName: cust.name, customerPhone: cust.phone, customerAddress: cust.address,
    patientType: patientType || null, patientAge: patientAge.trim() === '' ? null : Number(patientAge),
    doctorName: doc.name, doctorRegNo: doc.regNo,
    interState: inter, paymentMode: pay,
    items: cartItems,
  });

  const validatePatient = () => {
    const age = patientAge.trim() === '' ? null : Number(patientAge);
    if ((patientType === '') !== (age === null)) {
      setErr('Enter both patient type and age, or leave both blank.');
      return false;
    }
    if (age !== null && (!Number.isInteger(age) || age < 0 || age > 120)) {
      setErr('Patient age must be a whole number between 0 and 120 years.');
      return false;
    }
    if (patientType === 'PEDIATRIC' && age !== null && age >= 18) {
      setErr('Pediatric patient age must be under 18 years.');
      return false;
    }
    if (patientType === 'ADULT' && age !== null && age < 18) {
      setErr('Adult patient age must be 18 years or older.');
      return false;
    }
    return true;
  };

  const submit = async () => {
    if (!cart.length || busy || exceedsDiscountLimit) return;
    if (hasUnappliedDiscount) {
      setErr('Apply the edited discount before completing the bill.');
      return;
    }
    if (!validatePatient()) return;
    setBusy(true); setErr('');
    try {
      const { data } = await api.post('/sales', checkoutPayload());
      setInvoice(data); setCart([]); setCust(EMPTY_CUSTOMER);
      setPatientType(''); setPatientAge('');
      setPatientLookup({ status: 'idle', message: '' }); setDoc({ name: '', regNo: '' });
    } catch (e) { setErr(errMsg(e)); } finally { setBusy(false); }
  };

  useEffect(() => {
    const k = (e) => {
      if (e.key === 'F2') { e.preventDefault(); searchRef.current?.focus(); }
      if (e.key === 'F8') { e.preventDefault(); submit(); }
    };
    window.addEventListener('keydown', k);
    return () => window.removeEventListener('keydown', k);
  });

  return (
    <>
      <div className="head"><h1>New bill</h1><span style={{ color: 'var(--muted)' }}>F2 search | F8 complete bill</span></div>
      {err && <div className="alert err">{err}</div>}
      <div className="pos">
        <div>
          <select aria-label="Filter medicines by patient group" value={patientGroup} onChange={(e) => setPatientGroup(e.target.value)}>
            <option value="">All patient groups</option><option value="PEDIATRIC">Pediatric</option><option value="ADULT">Adult</option>
          </select>
          {patientGroup && <small style={{ color: 'var(--muted)' }}>Unclassified medicines are hidden. Set a patient group in Medicines to include them.</small>}
          <input ref={searchRef} autoFocus placeholder="Search by brand, salt or barcode" value={q} onChange={(e) => setQ(e.target.value)} />
          {hits.length > 0 && (
            <div className="hits">
              {!q.trim() && <div className="hits-label">Available medicines</div>}
              {hits.map((m) => (
                <button key={m.medicineId} className="hit" disabled={m.stock <= 0} onClick={() => add(m)}>
                  <span><b>{m.brandName}</b> <ScheduleBadge value={m.schedule} /> <small>{m.patientGroup || 'Not set'}</small><br /><small style={{ color: 'var(--muted)' }}>{m.genericName}</small></span>
                  <span>{m.stock > 0 ? searchStockDescription(m) : 'Out of stock'}</span>
                  <ExpiryChip value={m.nearestExpiry} />
                </button>
              ))}
            </div>
          )}
          {hits.length === 0 && (
            <div className="pos-empty">
              <strong>{q.trim() ? 'No active medicine matches this search.' : 'No medicines with stock are available in this branch yet.'}</strong>
              <p>Add or import the actual medicine, then receive an opening batch for the active branch. Only active, unexpired stock can be billed.</p>
              <div className="pos-empty-actions">
                {canAddMedicine && <Link className="btn sm" to="/medicines">Add/import medicine</Link>}
                {canReceiveStock && <Link className="btn ghost sm" to="/purchases">Receive stock</Link>}
              </div>
            </div>
          )}
          {hits.length > 0 && hits.every((medicine) => medicine.stock <= 0) && (
            <div className="pos-stock-note" role="status">
              These medicines have no sellable stock in the active branch.
              {canReceiveStock && <> <Link to="/purchases">Receive stock</Link> to make them available.</>}
            </div>
          )}
          <div className="scroll" style={{ marginTop: 14 }}>
            <table className="tbl">
              <thead><tr><th>Item</th><th className="num">MRP/package</th><th>Sell as</th><th>Qty</th><th>Discount %</th><th className="num">Total amount</th><th /></tr></thead>
              <tbody>
                {cart.map((i) => (
                  <tr key={i.medicineId}>
                    <td><b>{i.brandName}</b> <ScheduleBadge value={i.schedule} /><br /><small style={{ color: 'var(--muted)' }}>{stockDescription(i)}</small></td>
                    <td className="num">{money(i.mrp)}</td>
                    <td>
                      {supportsLooseUnitSale(i.dosageForm) ? (
                        <select aria-label={`Sell ${i.brandName} as`} value={i.saleUnit}
                          onChange={(e) => patch(i.medicineId, { saleUnit: e.target.value, qty: 1 })}>
                          <option value="PACK" disabled={Math.floor(i.stock / i.unitsPerPack) < 1}>
                            Pack ({i.unitsPerPack} {looseUnitLabel(i.dosageForm)}s · {money(i.mrp)})
                          </option>
                          <option value="UNIT">
                            Single {looseUnitLabel(i.dosageForm)} ({money(roundHalfUp(Number(i.mrp) / Number(i.unitsPerPack), 2))})
                          </option>
                        </select>
                      ) : (
                        <span>{packageDescription(i)}</span>
                      )}
                    </td>
                    <td><input className="qty" type="number" min="1"
                      max={i.saleUnit === 'PACK' ? Math.floor(i.stock / i.unitsPerPack) : i.stock}
                      value={i.qty}
                      onChange={(e) => {
                        const maxQty = i.saleUnit === 'PACK' ? Math.floor(i.stock / i.unitsPerPack) : i.stock;
                        patch(i.medicineId, { qty: Math.max(1, Math.min(maxQty, Number(e.target.value) || 1)) });
                      }} /></td>
                    <td>
                      <div className="discount-control">
                        <input className="qty" type="number" min="0" max={discountLimit} step="0.01" value={i.discountDraft}
                          onChange={(e) => patch(i.medicineId, { discountDraft: e.target.value })} />
                        <button className={`btn sm ${discountButtonLabel(i) === 'Applied' ? 'applied' : ''}`} onClick={() => applyDiscount(i)}>
                          {discountButtonLabel(i)}
                        </button>
                      </div>
                    </td>
                    <td className="num">{money(lineAmt(i))}</td>
                    <td><button className="link" onClick={() => remove(i.medicineId)}>Remove</button></td>
                  </tr>
                ))}
              </tbody>
            </table>
            {!cart.length && <div className="empty">Search for a medicine to add it to this bill. Batches are picked earliest-expiry first.</div>}
          </div>
        </div>

        <aside className="panel stack checkout-panel" aria-label="Customer and bill checkout">
          <div className="checkout-heading">
            <span className="checkout-heading-mark" aria-hidden="true">360</span>
            <div>
              <h2>Customer &amp; checkout</h2>
              <p>Patient details, payment and bill total</p>
            </div>
          </div>

          <section className="checkout-section">
            <div className="checkout-section-heading">
              <span className="checkout-step">01</span>
              <div><h3>Customer details</h3><p>Optional contact details for this bill</p></div>
            </div>
            <div className="checkout-fields">
              <label className="f">Patient type
                <select value={patientType} onChange={(e) => setPatientType(e.target.value)}>
                  <option value="">Select type</option>
                  <option value="PEDIATRIC">Pediatric</option>
                  <option value="ADULT">Adult</option>
                </select>
              </label>
              <label className="f">Age (years)
                <input type="number" min="0" max="120" step="1" value={patientAge}
                  onChange={(e) => setPatientAge(e.target.value)} />
              </label>
            </div>
            <small className="checkout-help">Enter both together. Pediatric: under 18; adult: 18+. Use 0 for under one year.</small>
            <div className="checkout-fields">
              <label className="f">Customer name{needsRx ? ' (required for prescription medicines)' : ''}
                <input maxLength={120} placeholder="Customer name (optional)" value={cust.name} readOnly={Boolean(cust.patientRegNo)}
                  onChange={(e) => setCust({ ...cust, name: e.target.value })} />
              </label>
              <label className="f">Mobile number
                <input maxLength={20} placeholder="Mobile number (optional)" value={cust.phone}
                  onChange={(e) => {
                    const phone = e.target.value;
                    if (cust.phone !== phone) { setPatientType(''); setPatientAge(''); }
                    setCust((current) => current.phone === phone ? current : {
                      ...current, phone, patientRegNo: '', name: current.patientRegNo ? '' : current.name,
                      address: current.patientRegNo ? '' : current.address,
                    });
                  }} />
              </label>
            </div>
            <label className="f full">Customer address
              <textarea rows={2} maxLength={500} placeholder="Address (optional)" value={cust.address}
                onChange={(e) => setCust({ ...cust, address: e.target.value })} />
            </label>
            {cust.patientRegNo && <div className="alert ok checkout-status">{patientLookup.message}</div>}
            {patientLookup.status === 'searching' && <p className="checkout-help" role="status">{patientLookup.message}</p>}
            {patientLookup.status === 'new' && (
              <div className="alert warn checkout-status">{cust.name.trim()
                ? 'New patient will be registered when you complete the bill.'
                : 'No registered patient found. Enter a name to register them at checkout.'}</div>
            )}
            {patientLookup.status === 'error' && <div className="alert err checkout-status" role="alert">{patientLookup.message}</div>}
          </section>

          {needsRx && <section className="checkout-section">
            <div className="checkout-section-heading">
              <div><h3>Prescription information</h3><p>Required only for prescription medicines</p></div>
            </div>
            {needsRx && !canRx && <div className="alert warn checkout-status">Only a registered pharmacist can complete a bill with prescription-only medicines.</div>}
            <div className="checkout-fields">
              <label className="f">Doctor name{needsRx ? ' (required)' : ''}
                <input placeholder="Doctor name" value={doc.name} onChange={(e) => setDoc({ ...doc, name: e.target.value })} />
              </label>
              <label className="f">Doctor registration no.
                <input placeholder="Registration number" value={doc.regNo} onChange={(e) => setDoc({ ...doc, regNo: e.target.value })} />
              </label>
            </div>
          </section>}

          <section className="checkout-section">
            <div className="checkout-section-heading">
              <span className="checkout-step">03</span>
              <div><h3>Payment</h3><p>Choose how this bill will be paid</p></div>
            </div>
            <label className="f">Payment method
              <select value={pay} onChange={(e) => setPay(e.target.value)}>
                <option value="CASH">Cash</option><option value="UPI">UPI</option><option value="CARD">Card</option><option value="CREDIT">Customer credit</option>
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

          <div className="checkout-total">
            <span>Estimated total<small>GST is included in the MRP, so it does not increase the bill total.</small></span>
            <strong>{money(est)}</strong>
          </div>
          <p className="checkout-help">Discount limit for your role: {discountLimit}%</p>
          {discountSettingsError && <div className="alert err checkout-status" role="alert">{discountSettingsError}</div>}
          {exceedsDiscountLimit && (
            <div className="alert warn checkout-status" role="status">
              This bill exceeds your discount limit of {discountLimit}%. Reduce the discount to continue.
            </div>
          )}
          {hasUnappliedDiscount && (
            <div className="alert warn checkout-status" role="status">
              Apply the edited discount before completing the bill.
            </div>
          )}
          <label className="checkout-checkbox">
            <input type="checkbox" checked disabled />
            <span>
              <strong>GST included in MRP</strong>
              <small>The listed medicine price already includes GST.</small>
            </span>
          </label>
          <button className="btn checkout-submit" disabled={!cart.length || busy || (needsRx && !canRx)
            || exceedsDiscountLimit || hasUnappliedDiscount} onClick={submit}>
            {busy ? 'Saving bill...' : 'Complete bill'}
          </button>
        </aside>
      </div>
      {invoice && <Invoice sale={invoice} onClose={() => setInvoice(null)} />}
    </>
  );
}

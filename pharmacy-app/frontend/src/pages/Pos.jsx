import { useEffect, useMemo, useRef, useState } from 'react';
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

const roundHalfUp = (value, places) => {
  const scale = 10 ** places;
  return Math.floor(value * scale + 0.5 + Number.EPSILON * scale) / scale;
};

export default function Pos() {
  const { hasRole } = useAuth();
  const [q, setQ] = useState('');
  const [patientGroup, setPatientGroup] = useState('');
  const [hits, setHits] = useState([]);
  const [cart, setCart] = useState([]);
  const [cust, setCust] = useState({ patientRegNo: '', name: '', phone: '' });
  const [patientLookup, setPatientLookup] = useState({ status: 'idle', message: '' });
  const [doc, setDoc] = useState({ name: '', regNo: '' });
  const [pay, setPay] = useState('CASH');
  const [inter, setInter] = useState(false);
  const [err, setErr] = useState('');
  const [busy, setBusy] = useState(false);
  const [invoice, setInvoice] = useState(null);
  const searchRef = useRef();
  const patientLookupSeq = useRef(0);
  const medicineLookupSeq = useRef(0);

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
              ? { ...current, patientRegNo: data.patientRegNo, name: data.name }
              : current);
            setPatientLookup({ status: 'registered', message: `Registered patient found: ${data.patientRegNo}` });
          } else {
            setCust((current) => normalizeMobileForLookup(current.phone) === normalizedPhone
              ? { ...current, patientRegNo: '', name: current.patientRegNo ? '' : current.name }
              : current);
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

  const add = (m) => {
    if (m.stock <= 0) return;
    setCart((c) => {
      const i = c.findIndex((x) => x.medicineId === m.medicineId);
      if (i >= 0) { const n = [...c]; n[i] = { ...n[i], qty: Math.min(n[i].qty + 1, m.stock) }; return n; }
      return [...c, {
        ...m, qty: 1, saleUnit: m.stock >= m.unitsPerPack ? 'PACK' : 'UNIT',
        discountAmountPerPack: 0, discountDraft: '0', discountApplied: false,
      }];
    });
    setQ('');
    searchRef.current?.focus();
  };
  const patch = (id, p) => setCart((c) => c.map((i) => (i.medicineId === id ? { ...i, ...p } : i)));
  const remove = (id) => setCart((c) => c.filter((i) => i.medicineId !== id));
  const applyDiscount = (item) => {
    const value = String(item.discountDraft).trim();
    const discountAmountPerPack = Number(value);
    if (!value || !Number.isFinite(discountAmountPerPack) || discountAmountPerPack < 0 || discountAmountPerPack > Number(item.mrp)) {
      setErr('Discount must be between ₹0 and the pack MRP.');
      return;
    }
    patch(item.medicineId, { discountAmountPerPack, discountApplied: true });
    setErr('');
  };

  const submit = async () => {
    if (!cart.length || busy) return;
    setBusy(true); setErr('');
    try {
      const { data } = await api.post('/sales', {
        customerName: cust.name, customerPhone: cust.phone,
        doctorName: doc.name, doctorRegNo: doc.regNo,
        interState: inter, paymentMode: pay,
        items: cart.map((i) => ({
          medicineId: i.medicineId,
          qty: Number(i.qty) * (i.saleUnit === 'PACK' ? Number(i.unitsPerPack) : 1),
          discountAmountPerPack: Number(i.discountAmountPerPack) || 0,
        })),
      });
      setInvoice(data); setCart([]); setCust({ patientRegNo: '', name: '', phone: '' });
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
                  <span>{m.stock > 0 ? <>{m.stock} units | {money(m.mrp)}/pack</> : 'Out of stock'}</span>
                  <ExpiryChip value={m.nearestExpiry} />
                </button>
              ))}
            </div>
          )}
          <div className="scroll" style={{ marginTop: 14 }}>
            <table className="tbl">
              <thead><tr><th>Item</th><th className="num">MRP/pack</th><th>Sell as</th><th>Qty</th><th>Discount ₹/pack</th><th className="num">Amount</th><th /></tr></thead>
              <tbody>
                {cart.map((i) => (
                  <tr key={i.medicineId}>
                    <td><b>{i.brandName}</b> <ScheduleBadge value={i.schedule} /><br /><small style={{ color: 'var(--muted)' }}>{i.unitsPerPack} units per pack, {i.stock} available</small></td>
                    <td className="num">{money(i.mrp)}</td>
                    <td>
                      <select value={i.saleUnit} onChange={(e) => patch(i.medicineId, { saleUnit: e.target.value, qty: 1 })}>
                        <option value="PACK" disabled={Math.floor(i.stock / i.unitsPerPack) < 1}>Pack</option>
                        <option value="UNIT">Unit</option>
                      </select>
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
                        <input className="qty" type="number" min="0" max={i.mrp} step="0.01" value={i.discountDraft}
                          onChange={(e) => patch(i.medicineId, { discountDraft: e.target.value, discountApplied: false })} />
                        <button className={`btn sm ${i.discountApplied ? 'applied' : ''}`} onClick={() => applyDiscount(i)}>
                          {i.discountApplied ? 'Applied' : 'Apply'}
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

        <div className="panel stack">
          <h2>Customer</h2>
          {cust.patientRegNo && <div className="alert ok">{patientLookup.message}</div>}
          {patientLookup.status === 'searching' && <small>{patientLookup.message}</small>}
          {patientLookup.status === 'new' && (
            <div className="alert warn">{cust.name.trim()
              ? 'New patient will be registered and assigned a patient number when you complete the bill.'
              : 'No registered patient found. Enter a name to register this patient at checkout.'}</div>
          )}
          {patientLookup.status === 'error' && <div className="alert err">{patientLookup.message}</div>}
          <input placeholder={needsRx ? 'Patient name (required)' : 'Patient name'} value={cust.name}
            readOnly={Boolean(cust.patientRegNo)} onChange={(e) => setCust({ ...cust, name: e.target.value })} />
          <input placeholder="Patient mobile no." value={cust.phone}
            onChange={(e) => {
              const phone = e.target.value;
              setCust((current) => current.phone === phone ? current : {
                ...current, phone, patientRegNo: '', name: current.patientRegNo ? '' : current.name,
              });
            }} />
          {needsRx && !canRx && <div className="alert warn">This bill has prescription-only medicines. Only a registered pharmacist can complete it.</div>}
          <input placeholder={needsRx ? 'Doctor name (required)' : 'Doctor name (optional)'} value={doc.name} onChange={(e) => setDoc({ ...doc, name: e.target.value })} />
          <input placeholder="Doctor registration no." value={doc.regNo} onChange={(e) => setDoc({ ...doc, regNo: e.target.value })} />
          <select value={pay} onChange={(e) => setPay(e.target.value)}>
            <option value="CASH">Cash</option><option value="UPI">UPI</option><option value="CARD">Card</option><option value="CREDIT">Customer credit</option>
          </select>
          <label className="row"><input type="checkbox" style={{ width: 'auto' }} checked={inter} onChange={(e) => setInter(e.target.checked)} /> Inter-state sale (IGST)</label>
          <div className="total big"><span>Estimated total</span><span>{money(est)}</span></div>
          <small style={{ color: 'var(--muted)' }}>The final amount, GST split and round-off are calculated on the server.</small>
          <button className="btn" disabled={!cart.length || busy || (needsRx && !canRx)} onClick={submit}>{busy ? 'Saving...' : 'Complete bill'}</button>
        </div>
      </div>
      {invoice && <Invoice sale={invoice} onClose={() => setInvoice(null)} />}
    </>
  );
}

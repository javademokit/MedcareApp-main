import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import api, { errMsg } from '../api';
import { useAuth } from '../auth';
import { RESTRICTED, STATUTORY_REGISTER_SCHEDULES } from '../config';
import { dateTime, money } from '../fmt';
import Invoice from '../components/Invoice';
import { ExpiryChip, ScheduleBadge } from '../components/ui';

const normalizeMobileForLookup = (phone) => {
  let digits = phone.replace(/\D/g, '');
  if (digits.length === 12 && digits.startsWith('91')) digits = digits.slice(2);
  if (digits.length === 11 && digits.startsWith('0')) digits = digits.slice(1);
  return digits.length === 10 ? digits : '';
};
const EMPTY_CUSTOMER = { patientRegNo: '', name: '', phone: '', address: '', gstin: '' };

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

// The bill being typed is kept in the browser, so switching pages, tabs or windows never loses it.
function readSavedBill(key) {
  try { return JSON.parse(localStorage.getItem(key) || 'null'); } catch { return null; }
}

export default function Pos() {
  const { hasRole, user } = useAuth();
  const billKey = `posBill:${user?.username || 'user'}:${hasRole('ADMIN') ? localStorage.getItem('selectedBranchId') || user?.branchId || '' : user?.branchId || ''}`;
  const savedBill = useRef(null);
  if (savedBill.current === null) savedBill.current = readSavedBill(billKey) || {};
  const sv = savedBill.current;
  const isAdmin = hasRole('ADMIN');
  const isPharmacist = hasRole('PHARMACIST');
  const canAddMedicine = hasRole('ADMIN', 'MANAGER', 'PHARMACIST');
  const canReceiveStock = hasRole('ADMIN', 'MANAGER', 'STOREKEEPER');
  const [q, setQ] = useState('');
  const [patientGroup, setPatientGroup] = useState('');
  const [patientType, setPatientType] = useState(sv.patientType || '');
  const [patientAge, setPatientAge] = useState(sv.patientAge || '');
  const [hits, setHits] = useState([]);
  const [cart, setCart] = useState(Array.isArray(sv.cart) ? sv.cart : []);
  const [cust, setCust] = useState({ ...EMPTY_CUSTOMER, ...(sv.cust || {}) });
  const [patientLookup, setPatientLookup] = useState({ status: 'idle', message: '' });
  const [doc, setDoc] = useState(sv.doc || { name: '', regNo: '' });
  const [pay, setPay] = useState(sv.pay || 'CASH');
  const [inter, setInter] = useState(!!sv.inter);
  const [points, setPoints] = useState(null);
  const [usePoints, setUsePoints] = useState(!!sv.usePoints);
  const [err, setErr] = useState('');
  const [busy, setBusy] = useState(false);
  const [invoice, setInvoice] = useState(null);
  const [drafts, setDrafts] = useState([]);
  const [draftError, setDraftError] = useState('');
  const [draftMessage, setDraftMessage] = useState('');
  const [draftLoading, setDraftLoading] = useState(false);
  const [draftSaving, setDraftSaving] = useState(false);
  const [openingDraftId, setOpeningDraftId] = useState('');
  const [activeDraftId, setActiveDraftId] = useState(sv.activeDraftId || '');
  const [discountSettings, setDiscountSettings] = useState(null);
  const [discountSettingsError, setDiscountSettingsError] = useState('');
  const [branchPharmacists, setBranchPharmacists] = useState([]);
  const [branchPharmacistsError, setBranchPharmacistsError] = useState('');
  const [selectedDispensingPharmacist, setSelectedDispensingPharmacist] = useState(sv.pharmacist || '');
  const searchRef = useRef();
  const patientLookupSeq = useRef(0);
  const medicineLookupSeq = useRef(0);
  const draftLoadSeq = useRef(0);

  useEffect(() => {
    const empty = cart.length === 0 && !cust.phone && !cust.name && !cust.address && !cust.gstin && !doc.name;
    try {
      if (empty) localStorage.removeItem(billKey);
      else localStorage.setItem(billKey, JSON.stringify({
        cart, cust, patientType, patientAge, doc, pay, inter, usePoints, activeDraftId, pharmacist: selectedDispensingPharmacist,
      }));
    } catch { /* storage full or blocked: the bill still works, it just is not kept */ }
  }, [billKey, cart, cust, patientType, patientAge, doc, pay, inter, usePoints, activeDraftId, selectedDispensingPharmacist]);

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

  const activeBranchId = isAdmin
    ? localStorage.getItem('selectedBranchId') || user?.branchId
    : user?.branchId;

  const loadDrafts = useCallback(async () => {
    const sequence = ++draftLoadSeq.current;
    if (!activeBranchId) {
      setDrafts([]);
      setDraftLoading(false);
      return;
    }
    setDraftLoading(true);
    try {
      const { data } = await api.get('/sales/drafts');
      if (sequence === draftLoadSeq.current) {
        setDrafts(data);
        setDraftError('');
      }
    } catch (e) {
      if (sequence === draftLoadSeq.current) setDraftError(errMsg(e));
    } finally {
      if (sequence === draftLoadSeq.current) setDraftLoading(false);
    }
  }, [activeBranchId]);

  useEffect(() => {
    setDrafts([]);
    setDraftError('');
    loadDrafts();
  }, [loadDrafts]);

  useEffect(() => {
    if (!isAdmin || isPharmacist) return undefined;
    let active = true;
    api.get('/users')
      .then(({ data }) => {
        if (!active) return;
        const eligible = data.filter((candidate) =>
          candidate.active && candidate.branchId === activeBranchId
          && candidate.roles?.includes('PHARMACIST') && candidate.pharmacistRegNo?.trim());
        setBranchPharmacists(eligible);
        setSelectedDispensingPharmacist((current) =>
          eligible.some((candidate) => candidate.username === current)
            ? current
            : eligible.length === 1 ? eligible[0].username : '');
        setBranchPharmacistsError('');
      })
      .catch((e) => {
        if (!active) return;
        setBranchPharmacists([]);
        setSelectedDispensingPharmacist('');
        setBranchPharmacistsError(errMsg(e));
      });
    return () => { active = false; };
  }, [activeBranchId, isAdmin, isPharmacist]);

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
              ? { ...current, patientRegNo: data.patientRegNo, name: data.name || '', address: data.address || '' }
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

  useEffect(() => {
    const n = normalizeMobileForLookup(cust.phone);
    setUsePoints(false);
    if (!n) { setPoints(null); return undefined; }
    let live = true;
    const t = setTimeout(() => {
      api.get('/loyalty/points', { params: { phone: n } })
        .then(({ data }) => { if (live) setPoints(data); })
        .catch(() => { if (live) setPoints(null); });
    }, 350);
    return () => { live = false; clearTimeout(t); };
  }, [cust.phone, cust.patientRegNo]);

  const needsRx = cart.some((i) => RESTRICTED.includes(i.schedule));
  const needsStatutoryDetails = cart.some((i) => STATUTORY_REGISTER_SCHEDULES.includes(i.schedule));
  const canRx = isPharmacist || (isAdmin && branchPharmacists.some(
    (candidate) => candidate.username === selectedDispensingPharmacist));
  const lineAmt = (i) => {
    const unitPrice = roundHalfUp(Number(i.mrp) / Number(i.unitsPerPack), 6);
    const units = Number(i.qty) * (i.saleUnit === 'PACK' ? Number(i.unitsPerPack) : 1);
    const gross = unitPrice * units;
    const discount = Number(i.discountAmountPerPack) * units / Number(i.unitsPerPack);
    return roundHalfUp(gross - discount, 2);
  };
  const est = useMemo(() => roundHalfUp(cart.reduce((s, i) => s + lineAmt(i), 0), 2), [cart]);
  const canRedeem = Boolean(points?.enabled && points?.registered && points.redeemableBlocks > 0);
  const redeemBlocks = canRedeem
    ? Math.min(points.redeemableBlocks, Math.floor(est / Number(points.redeemValue || 1)))
    : 0;
  const redeemPointsNow = usePoints ? redeemBlocks * (points?.redeemPoints || 0) : 0;
  const pointsDiscountNow = usePoints ? redeemBlocks * Number(points?.redeemValue || 0) : 0;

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
  const exceedsAvailableStock = cart.some((item) => {
    const units = Number(item.qty) * (item.saleUnit === 'PACK' ? Number(item.unitsPerPack) : 1);
    return units > Number(item.stock);
  });
  const hasCurrentWork = cart.length > 0 || cust.name.trim() || cust.phone.trim() || cust.address.trim()
    || patientType || patientAge || doc.name.trim() || doc.regNo.trim() || inter || pay !== 'CASH';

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
  const resetCurrentInvoice = () => {
    patientLookupSeq.current += 1;
    setCart([]);
    setCust(EMPTY_CUSTOMER);
    setPatientType('');
    setPatientAge('');
    setPatientLookup({ status: 'idle', message: '' });
    setDoc({ name: '', regNo: '' });
    setPay('CASH');
    setInter(false);
    setUsePoints(false);
    setSelectedDispensingPharmacist(branchPharmacists.length === 1 ? branchPharmacists[0].username : '');
    setActiveDraftId('');
    setQ('');
    setErr('');
    try { localStorage.removeItem(billKey); } catch { /* ignore */ }
  };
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
    customerName: cust.name, customerPhone: cust.phone, customerAddress: cust.address, customerGstin: (cust.gstin || '').trim() || null,
    patientType: patientType || null, patientAge: patientAge.trim() === '' ? null : Number(patientAge),
    doctorName: doc.name, doctorRegNo: doc.regNo,
    dispensingPharmacistUsername: needsRx && isAdmin && !isPharmacist
      ? selectedDispensingPharmacist || null : null,
    interState: inter, paymentMode: pay, redeemPoints: redeemPointsNow || null,
    items: cartItems,
  });

  const validatePatient = () => {
    if (!normalizeMobileForLookup(cust.phone)) {
      setErr('Enter a valid 10-digit Indian mobile number.');
      return false;
    }
    const age = patientAge.trim() === '' ? null : Number(patientAge);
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

  const saveDraft = async () => {
    if (!cart.length || busy || draftSaving) return;
    setDraftSaving(true);
    setErr('');
    setDraftError('');
    setDraftMessage('');
    const request = {
      customerName: cust.name || null,
      customerPhone: cust.phone || null,
      customerAddress: cust.address || null,
      patientType: patientType || null,
      patientAge: patientAge || null,
      doctorName: doc.name || null,
      doctorRegNo: doc.regNo || null,
      dispensingPharmacistUsername: selectedDispensingPharmacist || null,
      interState: inter,
      paymentMode: pay,
      items: cart.map((item) => ({
        medicineId: item.medicineId,
        qty: Number(item.qty),
        saleUnit: item.saleUnit || 'PACK',
        discountAmountPerPack: Number(item.discountAmountPerPack) || 0,
        discountDraft: String(item.discountDraft ?? '0'),
        appliedDiscountPercent: item.appliedDiscountPercent == null ? null : Number(item.appliedDiscountPercent),
        brandName: item.brandName,
        genericName: item.genericName || null,
        dosageForm: item.dosageForm || null,
        schedule: item.schedule,
        gstPercent: Number(item.gstPercent) || 0,
        unitsPerPack: Number(item.unitsPerPack),
        stock: Number(item.stock),
        mrp: item.mrp == null ? null : Number(item.mrp),
        nearestExpiry: item.nearestExpiry || null,
        patientGroup: item.patientGroup || null,
      })),
    };
    try {
      if (activeDraftId) await api.put(`/sales/drafts/${activeDraftId}`, request);
      else await api.post('/sales/drafts', request);
      setActiveDraftId('');
      resetCurrentInvoice();
      setDraftMessage('Draft saved. You can start another invoice or reopen it from Saved drafts.');
      await loadDrafts();
    } catch (e) {
      setErr(errMsg(e));
    } finally {
      setDraftSaving(false);
    }
  };

  const openDraft = async (id) => {
    if (hasCurrentWork && !window.confirm('This invoice has unsaved changes. Discard them and open the saved draft?')) return;
    setOpeningDraftId(id);
    setDraftError('');
    setErr('');
    setDraftMessage('');
    try {
      const { data: draft } = await api.get(`/sales/drafts/${id}`);
      const restoredCart = await Promise.all(draft.items.map(async (item) => {
        try {
          const { data: medicine } = await api.get(`/sales/lookup/${encodeURIComponent(item.medicineId)}`);
          return {
            ...item,
            ...medicine,
            qty: item.qty,
            saleUnit: item.saleUnit,
            discountAmountPerPack: item.discountAmountPerPack,
            discountDraft: item.discountDraft,
            appliedDiscountPercent: item.appliedDiscountPercent,
            mrp: medicine.mrp ?? item.mrp,
            stock: Number(medicine.stock ?? 0),
            nearestExpiry: medicine.nearestExpiry ?? item.nearestExpiry,
          };
        } catch (e) {
          if (e.response?.status !== 404) throw e;
          return { ...item, stock: 0, nearestExpiry: null };
        }
      }));
      setCart(restoredCart);
      setCust({
        patientRegNo: '',
        name: draft.customerName || '',
        phone: draft.customerPhone || '',
        address: draft.customerAddress || '',
      });
      setPatientType(draft.patientType || '');
      setPatientAge(draft.patientAge || '');
      setPatientLookup({ status: 'idle', message: '' });
      setDoc({ name: draft.doctorName || '', regNo: draft.doctorRegNo || '' });
      setSelectedDispensingPharmacist(draft.dispensingPharmacistUsername || '');
      setPay(draft.paymentMode || 'CASH');
      setInter(Boolean(draft.interState));
      setActiveDraftId(draft.id);
      setQ('');
      setDraftMessage('Draft opened. Stock and prices are refreshed and will be checked again when the invoice is generated.');
    } catch (e) {
      setErr(errMsg(e));
    } finally {
      setOpeningDraftId('');
    }
  };

  const deleteDraft = async (draft) => {
    if (!window.confirm(`Delete the saved draft for ${draft.customerName || draft.customerPhone || 'this customer'}?`)) return;
    setOpeningDraftId(draft.id);
    setDraftError('');
    try {
      await api.delete(`/sales/drafts/${draft.id}`);
      if (activeDraftId === draft.id) {
        setActiveDraftId('');
        setDraftMessage('Draft deleted. The current invoice remains open as an unsaved invoice.');
      }
      await loadDrafts();
    } catch (e) {
      setDraftError(errMsg(e));
    } finally {
      setOpeningDraftId('');
    }
  };

  const submit = async () => {
    if (!cart.length || busy || draftSaving || exceedsDiscountLimit || exceedsAvailableStock) return;
    if (needsRx && !canRx) {
      setErr('Select an active registered Pharmacist linked to this branch to dispense prescription medicines.');
      return;
    }
    if (hasUnappliedDiscount) {
      setErr('Apply the edited discount before completing the bill.');
      return;
    }
    if (!validatePatient()) return;
    setBusy(true); setErr('');
    try {
      const { data } = await api.post('/sales', checkoutPayload());
      setInvoice(data);
      const completedDraftId = activeDraftId;
      resetCurrentInvoice();
      if (completedDraftId) {
        try {
          await api.delete(`/sales/drafts/${completedDraftId}`);
          setDraftMessage('Invoice generated. Its saved draft was removed.');
        } catch (draftDeleteError) {
          setDraftMessage(`Invoice generated, but its saved draft could not be removed (${errMsg(draftDeleteError)}). Delete it from Saved drafts to avoid using it again.`);
        }
        await loadDrafts();
      }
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
      {err && <div className="alert err">{err}</div>}
      {draftMessage && <div className="alert ok" role="status">{draftMessage}</div>}
      {draftError && <div className="alert err" role="alert">{draftError}</div>}
      <details className="panel sale-drafts" open={drafts.length > 0}>
        <summary>Saved drafts ({drafts.length})</summary>
        <p className="checkout-help">Drafts are private to your login and active branch. Stock is not reserved; availability and prices are refreshed when you reopen a draft and checked again at checkout.</p>
        {draftLoading && <p className="checkout-help" role="status">Loading saved drafts...</p>}
        {!draftLoading && !drafts.length && <p className="checkout-help">No saved drafts for this branch.</p>}
        {drafts.map((draft) => (
          <div className="sale-draft-row" key={draft.id}>
            <div className="sale-draft-summary">
              <strong>{draft.customerName || draft.customerPhone || 'Customer not added'}</strong>
              <span>{draft.customerName && draft.customerPhone ? `${draft.customerPhone} · ` : ''}{draft.itemCount} {draft.itemCount === 1 ? 'item' : 'items'} · saved {dateTime(draft.updatedAt)}</span>
              {activeDraftId === draft.id && <small>Currently open</small>}
            </div>
            <div className="row">
              <button className="btn ghost sm" disabled={Boolean(openingDraftId) || draftSaving || busy}
                onClick={() => openDraft(draft.id)}>
                {openingDraftId === draft.id ? 'Opening...' : 'Open'}
              </button>
              <button className="link" disabled={Boolean(openingDraftId) || draftSaving || busy}
                onClick={() => deleteDraft(draft)}>Delete</button>
            </div>
          </div>
        ))}
      </details>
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
              <div><h3>Customer details</h3><p>Start with the mobile number; the rest is optional</p></div>
            </div>
            <div className="checkout-fields">
              <label className="f">Mobile number
                <span style={{ display: 'flex', alignItems: 'stretch' }}>
                  <span style={{ display: 'inline-flex', alignItems: 'center', padding: '0 10px', border: '1px solid var(--border, #d5dedb)', borderRight: 0, borderRadius: '8px 0 0 8px', background: 'rgba(15,138,102,.08)', fontWeight: 700 }}>+91</span>
                  <input required type="tel" inputMode="numeric" maxLength={14} placeholder="10-digit mobile number" value={cust.phone}
                    style={{ borderRadius: '0 8px 8px 0', flex: 1, minWidth: 0 }}
                    onChange={(e) => {
                      let phone = e.target.value.replace(/\D/g, '');
                      if (phone.length > 10 && phone.startsWith('91')) phone = phone.slice(2);
                      if (phone.length > 10 && phone.startsWith('0')) phone = phone.slice(1);
                      phone = phone.slice(0, 10);
                      if (cust.phone !== phone) { setPatientType(''); setPatientAge(''); }
                      setCust((current) => current.phone === phone ? current : {
                        ...current, phone, patientRegNo: '', name: current.patientRegNo ? '' : current.name,
                        address: current.patientRegNo ? '' : current.address,
                      });
                    }} />
                </span>
              </label>
              <label className="f">Customer name{needsStatutoryDetails ? ' (required for H1/X/NDPS register entries)' : ' (optional)'}
                <input required={needsStatutoryDetails} maxLength={120} placeholder="Customer name (optional)" value={cust.name} readOnly={Boolean(cust.patientRegNo && cust.name)}
                  onChange={(e) => setCust({ ...cust, name: e.target.value })} />
              </label>
            </div>
            {patientLookup.status === 'searching' && <p className="checkout-help" role="status">Checking customer…</p>}
            {cust.patientRegNo && (
              <div className="alert ok checkout-status">✔ Registered customer{cust.name ? `: ${cust.name}` : ''} ({cust.patientRegNo})</div>
            )}
            {patientLookup.status === 'new' && !cust.patientRegNo && (
              <div className="alert warn checkout-status">New customer — will be registered automatically when you complete the bill{cust.name.trim() ? '' : ' (name is optional)'}.</div>
            )}
            {patientLookup.status === 'error' && <div className="alert err checkout-status" role="alert">{patientLookup.message}</div>}
            {points?.enabled && points?.registered && (
              <div className={`pts-box ${canRedeem ? 'ok' : 'none'}`}>
                <div>
                  <strong>Reward points: {points.points}</strong>
                  <small>
                    {canRedeem
                      ? `Worth ₹${points.redeemableValue} (${points.redeemPoints} points = ₹${points.redeemValue}). This bill earns +${points.pointsPerBill}.`
                      : `—  Need ${Math.max(0, points.redeemPoints - points.points)} more points to redeem (${points.redeemPoints} points = ₹${points.redeemValue}). This bill earns +${points.pointsPerBill}.`}
                  </small>
                </div>
                <label className="pts-apply" style={canRedeem ? undefined : { opacity: 0.55, cursor: 'not-allowed' }}>
                  <input type="checkbox" style={{ width: 'auto', margin: 0 }} checked={usePoints}
                    disabled={!canRedeem || redeemBlocks < 1}
                    onChange={(e) => setUsePoints(e.target.checked)} />
                  <span>
                    {!canRedeem
                      ? `Redeem ${points.redeemPoints} points (−₹${points.redeemValue}) · not enough points`
                      : redeemBlocks < 1 ? 'Add items first, then apply points'
                        : `Redeem ${redeemBlocks * points.redeemPoints} points (−₹${redeemBlocks * Number(points.redeemValue)})`}
                  </span>
                </label>
              </div>
            )}
            <label className="f full">Address (optional)
              <textarea rows={2} maxLength={500} placeholder="House no., street, area" value={cust.address}
                onChange={(e) => setCust({ ...cust, address: e.target.value })} />
            </label>
            <label className="f full">Customer GSTIN (only for clinics, hospitals and other registered buyers)
              <input maxLength={15} placeholder="Leave empty for normal customers" value={cust.gstin || ''}
                onChange={(e) => setCust({ ...cust, gstin: e.target.value.toUpperCase() })} />
            </label>
            <div className="checkout-fields">
              <label className="f">Medicine type (optional)
                <select value={patientType} onChange={(e) => setPatientType(e.target.value)}>
                  <option value="">Select type</option>
                  <option value="PEDIATRIC">Pediatric</option>
                  <option value="ADULT">Adult</option>
                </select>
              </label>
              <label className="f">Refer doctor name{needsStatutoryDetails ? ' (required)' : ' (optional)'}
                <input required={needsStatutoryDetails} placeholder="Doctor name" value={doc.name} onChange={(e) => setDoc({ ...doc, name: e.target.value })} />
              </label>
            </div>
          </section>

          {needsRx && <section className="checkout-section">
            <div className="checkout-section-heading">
              <div><h3>Pharmacist for prescription medicines</h3><p>Doctor and customer names are required only for H1/X/NDPS register entries.</p></div>
            </div>
            {needsRx && isAdmin && !isPharmacist && (
              <>
                {branchPharmacistsError && <div className="alert err checkout-status" role="alert">{branchPharmacistsError}</div>}
                {branchPharmacists.length ? (
                  <label className="f">Dispensing pharmacist
                    <select required value={selectedDispensingPharmacist}
                      onChange={(event) => setSelectedDispensingPharmacist(event.target.value)}>
                      <option value="">Select a registered Pharmacist</option>
                      {branchPharmacists.map((candidate) => (
                        <option key={candidate.id} value={candidate.username}>
                          {candidate.fullName} ({candidate.pharmacistRegNo})
                        </option>
                      ))}
                    </select>
                    <small>The Admin creates this bill; the selected registered Pharmacist is recorded as dispenser.</small>
                  </label>
                ) : !branchPharmacistsError ? (
                  <div className="alert warn checkout-status">
                    No active registered Pharmacist is linked to this branch. Create or activate a Pharmacist account before billing prescription medicines.
                  </div>
                ) : null}
              </>
            )}
            {needsRx && !canRx && <div className="alert warn checkout-status">A registered Pharmacist must dispense prescription-only medicines. Admins must select an active Pharmacist linked to this branch.</div>}
          </section>}

          <section className="checkout-section">
            <div className="checkout-section-heading">
              <span className="checkout-step">02</span>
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
          {pointsDiscountNow > 0 && (
            <div className="checkout-total" style={{ background: '#eaf7f1' }}>
              <span>After reward points<small>{redeemPointsNow} points used</small></span>
              <strong>{money(Math.max(0, est - pointsDiscountNow))}</strong>
            </div>
          )}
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
          {exceedsAvailableStock && (
            <div className="alert warn checkout-status" role="status">
              Stock changed since this draft was saved. Reduce or remove affected quantities before generating the invoice.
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
            || draftSaving || exceedsDiscountLimit || hasUnappliedDiscount || exceedsAvailableStock} onClick={submit}>
            {busy ? 'Saving bill...' : 'Complete bill'}
          </button>
          <button className="btn ghost checkout-submit" disabled={!cart.length || busy || draftSaving || Boolean(openingDraftId)}
            onClick={saveDraft}>
            {draftSaving ? 'Saving draft...' : 'Save draft & start next invoice'}
          </button>
        </aside>
      </div>
      {invoice && <Invoice sale={invoice} onClose={() => setInvoice(null)} />}
    </>
  );
}

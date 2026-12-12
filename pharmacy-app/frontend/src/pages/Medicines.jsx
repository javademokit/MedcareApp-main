import { useCallback, useEffect, useRef, useState } from 'react';
import { useLocation, useNavigate } from 'react-router-dom';
import api, { errMsg } from '../api';
import { useAuth } from '../auth';
import { dateTime, money, stockRequestPatientRange, stockRequestStatusLabel } from '../fmt';
import { Empty, Field, Modal, ScheduleBadge } from '../components/ui';

const blank = { brandName: '', genericName: '', manufacturer: '', dosageForm: 'Tablet', unitsPerPack: 10, hsnCode: '', gstPercent: 12, schedule: 'OTC', storage: 'ROOM', reorderLevel: 0, barcode: '', patientGroup: '', dosingRules: [] };

export default function Medicines() {
  const { hasRole } = useAuth();
  const location = useLocation();
  const navigate = useNavigate();
  const canEdit = hasRole('ADMIN', 'MANAGER', 'PHARMACIST');
  const [rows, setRows] = useState([]);
  const [mrpByMedicineId, setMrpByMedicineId] = useState({});
  const [mrpError, setMrpError] = useState('');
  const [catalogImporting, setCatalogImporting] = useState(false);
  const [catalogError, setCatalogError] = useState('');
  const [catalogResult, setCatalogResult] = useState(null);
  const [q, setQ] = useState('');
  const [patientGroup, setPatientGroup] = useState('');
  const [form, setForm] = useState(null);
  const [stockRequestReturn, setStockRequestReturn] = useState(null);
  const [err, setErr] = useState('');
  const [requestOpen, setRequestOpen] = useState(false);
  const [request, setRequest] = useState({
    medicineId: '', medicineName: '', mobileNo: '', requestedUnits: 1, notes: '',
    patientGroup: '', minAgeYears: '', maxAgeYears: '',
  });
  const [requestErr, setRequestErr] = useState('');
  const [requestLoadErr, setRequestLoadErr] = useState('');
  const [myRequests, setMyRequests] = useState([]);
  const [refreshingRequests, setRefreshingRequests] = useState(false);
  const [requesting, setRequesting] = useState(false);
  const medicineListSeq = useRef(0);
  const catalogImportInput = useRef(null);
  const canRequest = hasRole('ADMIN', 'MANAGER', 'PHARMACIST', 'CASHIER', 'STOREKEEPER');

  useEffect(() => {
    if (!location.state?.openMedicineForm || !canEdit) return;
    const stockRequest = location.state.stockRequest || null;
    setErr('');
    setStockRequestReturn(stockRequest);
    setForm({ ...blank, brandName: stockRequest?.medicineName || '', dosingRules: [] });
    navigate(location.pathname, { replace: true, state: null });
  }, [canEdit, location.pathname, location.state, navigate]);

  const load = () => {
    const sequence = ++medicineListSeq.current;
    return api.get('/medicines', { params: { q, patientGroup: patientGroup || undefined } })
      .then((r) => { if (sequence === medicineListSeq.current) setRows(r.data); });
  };
  useEffect(() => {
    let cancelled = false;
    api.get('/inventory/batches').then(({ data }) => {
      const now = new Date();
      const today = [
        now.getFullYear(),
        String(now.getMonth() + 1).padStart(2, '0'),
        String(now.getDate()).padStart(2, '0'),
      ].join('-');
      const currentMrps = {};
      data.forEach((batch) => {
        if (batch.status !== 'ACTIVE' || batch.qtyAvailable <= 0
          || !batch.expiryDate || batch.expiryDate <= today
          || batch.mrp == null || currentMrps[batch.medicineId] != null) return;
        currentMrps[batch.medicineId] = batch.mrp;
      });
      if (!cancelled) {
        setMrpByMedicineId(currentMrps);
        setMrpError('');
      }
    }).catch((error) => {
      if (!cancelled) setMrpError(errMsg(error));
    });
    return () => { cancelled = true; };
  }, []);
  const importMedicineExcel = async (event) => {
    const file = event.target.files?.[0];
    event.target.value = '';
    if (!file) return;
    setCatalogError('');
    setCatalogResult(null);
    setCatalogImporting(true);
    const formData = new FormData();
    formData.append('file', file);
    try {
      const { data } = await api.post('/medicines/import', formData);
      setCatalogResult(data);
      await load();
    } catch (error) {
      setCatalogError(errMsg(error));
    } finally {
      setCatalogImporting(false);
    }
  };
  useEffect(() => {
    const t = setTimeout(load, 250);
    return () => {
      clearTimeout(t);
      medicineListSeq.current += 1;
    };
  }, [q, patientGroup]);
  const loadMyRequests = useCallback(async () => {
    const { data } = await api.get('/stock-requests/mine');
    setMyRequests(data);
    setRequestLoadErr('');
  }, []);
  useEffect(() => {
    if (!canRequest) return undefined;
    const refresh = () => loadMyRequests().catch((e) => setRequestLoadErr(errMsg(e)));
    refresh();
    const interval = window.setInterval(refresh, 15000);
    return () => window.clearInterval(interval);
  }, [canRequest, loadMyRequests]);

  const save = async (e) => {
    e.preventDefault(); setErr('');
    const asNumberOrNull = (value) => value === '' || value == null ? null : Number(value);
    const body = {
      ...form,
      unitsPerPack: +form.unitsPerPack,
      gstPercent: +form.gstPercent,
      reorderLevel: +form.reorderLevel,
      patientGroup: form.patientGroup || null,
      dosingRules: (form.dosingRules || []).map((rule) => ({
        ...rule,
        minAgeMonths: asNumberOrNull(rule.minAgeMonths),
        maxAgeMonths: asNumberOrNull(rule.maxAgeMonths),
        minWeightKg: asNumberOrNull(rule.minWeightKg),
        maxWeightKg: asNumberOrNull(rule.maxWeightKg),
        doseMgPerKg: asNumberOrNull(rule.doseMgPerKg),
        fixedDoseMg: asNumberOrNull(rule.fixedDoseMg),
        maxDailyDoseMg: asNumberOrNull(rule.maxDailyDoseMg),
        timesPerDay: asNumberOrNull(rule.timesPerDay),
      })),
    };
    try {
      if (form.id) {
        await api.put(`/medicines/${form.id}`, body);
      } else {
        const { data: created } = await api.post('/medicines', body);
        if (stockRequestReturn) {
          if (!created?.id) {
            setErr('Medicine was created, but its ID was not returned. Open Purchases to continue stock entry.');
            return;
          }
          const request = {
            ...stockRequestReturn,
            medicineId: created.id,
            medicineName: created.brandName || form.brandName,
          };
          setForm(null);
          setStockRequestReturn(null);
          navigate('/purchases', { state: { stockRequest: request } });
          return;
        }
      }
      setForm(null); load();
    } catch (x) { setErr(errMsg(x)); }
  };
  const set = (k) => (e) => setForm({ ...form, [k]: e.target.value });
  const updateDosingRule = (index, key, value) => setForm((current) => ({
    ...current,
    dosingRules: (current.dosingRules || []).map((rule, i) => i === index ? { ...rule, [key]: value } : rule),
  }));
  const addDosingRule = () => setForm((current) => ({
    ...current,
    dosingRules: [...(current.dosingRules || []), { group: 'PEDIATRIC', doseType: 'WEIGHT_BASED' }],
  }));
  const removeDosingRule = (index) => setForm((current) => ({
    ...current,
    dosingRules: current.dosingRules.filter((_, i) => i !== index),
  }));
  const openRequest = () => {
    const match = rows.length === 1 ? rows[0] : null;
    setRequest({
      medicineId: match?.id || '',
      medicineName: match?.brandName || q.trim(),
      mobileNo: '',
      requestedUnits: 1,
      notes: '',
      patientGroup: '',
      minAgeYears: '',
      maxAgeYears: '',
    });
    setRequestErr('');
    setRequestOpen(true);
  };
  const submitRequest = async (e) => {
    e.preventDefault();
    setRequestErr('');
    const minAgeYears = request.minAgeYears === '' ? null : Number(request.minAgeYears);
    const maxAgeYears = request.maxAgeYears === '' ? null : Number(request.maxAgeYears);
    if ((minAgeYears != null || maxAgeYears != null) && !request.patientGroup) {
      setRequestErr('Choose a patient group before entering an age range.');
      return;
    }
    if ([minAgeYears, maxAgeYears].some((age) => age != null && !Number.isInteger(age))) {
      setRequestErr('Age range must use whole years.');
      return;
    }
    if (minAgeYears != null && maxAgeYears != null && minAgeYears > maxAgeYears) {
      setRequestErr('Minimum age cannot be greater than maximum age.');
      return;
    }
    if (request.patientGroup === 'PEDIATRIC' && (minAgeYears >= 18 || maxAgeYears >= 18)) {
      setRequestErr('Pediatric age range must be under 18 years.');
      return;
    }
    if (request.patientGroup === 'ADULT' && ((minAgeYears != null && minAgeYears < 18)
      || (maxAgeYears != null && maxAgeYears < 18))) {
      setRequestErr('Adult age range must be 18 years or older.');
      return;
    }
    setRequesting(true);
    try {
      await api.post('/stock-requests', {
        ...request,
        requestedUnits: Number(request.requestedUnits),
        patientGroup: request.patientGroup || null,
        minAgeYears,
        maxAgeYears,
      });
      setRequestOpen(false);
      loadMyRequests().catch((e) => setRequestLoadErr(`Request sent, but the list could not refresh: ${errMsg(e)}`));
    } catch (e) {
      setRequestErr(errMsg(e));
    } finally {
      setRequesting(false);
    }
  };

  return (
    <>
      <div className="head">
        <h1>Medicines</h1>
        <div className="row">
          <input style={{ width: 260 }} placeholder="Search brand, salt or barcode" value={q} onChange={(e) => setQ(e.target.value)} />
          <select aria-label="Filter by patient group" value={patientGroup} onChange={(e) => setPatientGroup(e.target.value)}>
            <option value="">All patient groups</option><option value="PEDIATRIC">Pediatric</option><option value="ADULT">Adult</option>
          </select>
          {canEdit && <button className="btn" onClick={() => { setErr(''); setStockRequestReturn(null); setForm({ ...blank }); }}>Add medicine</button>}
          {hasRole('ADMIN') && <>
            <button className="btn ghost" disabled={catalogImporting} onClick={() => catalogImportInput.current?.click()}>{catalogImporting ? 'Importing...' : 'Import medicines'}</button>
            <input ref={catalogImportInput} type="file" accept=".xlsx" hidden onChange={importMedicineExcel} />
          </>}
          {canRequest && <button className="btn ghost" onClick={openRequest}>Request stock / medicine</button>}
        </div>
      </div>
      {catalogError && <div className="alert err" role="alert">{catalogError}</div>}
      {mrpError && <div className="alert err" role="alert">Could not load current medicine MRP: {mrpError}</div>}
      {catalogResult && <div className={`alert ${catalogResult.rejected ? 'warn' : 'ok'}`} role="status">
        <b>Imported {catalogResult.imported}; rejected {catalogResult.rejected}.</b>
        {!!catalogResult.errors?.length && <ul className="import-errors">{catalogResult.errors.map((message, index) => <li key={index}>{message}</li>)}</ul>}
      </div>}
      {err && !form && <div className="alert err">{err}</div>}
      <div className="scroll">
        <table className="tbl">
          <thead><tr><th>Brand</th><th className="num" title="From the first active, unexpired batch with stock">Current MRP / pack</th><th>Salt / generic</th><th>Patient group</th><th>Schedule</th><th className="num">Units/pack</th><th className="num">GST %</th><th>HSN</th><th className="num">Reorder at</th><th /></tr></thead>
          <tbody>
            {rows.map((m) => (
              <tr key={m.id}>
                <td><b>{m.brandName}</b><br /><small style={{ color: 'var(--muted)' }}>{m.manufacturer}</small></td>
                <td className="num" title={mrpByMedicineId[m.id] == null ? 'No active batch with available stock' : undefined}>
                  {mrpByMedicineId[m.id] == null ? '—' : money(mrpByMedicineId[m.id])}
                </td>
                <td>{m.genericName}</td><td>{m.patientGroup || 'Not set'}</td><td><ScheduleBadge value={m.schedule} /></td>
                <td className="num">{m.unitsPerPack}</td><td className="num">{Number(m.gstPercent)}</td><td>{m.hsnCode}</td><td className="num">{m.reorderLevel}</td>
                <td>{canEdit && <button className="link" onClick={() => { setErr(''); setStockRequestReturn(null); setForm({ ...m }); }}>Edit</button>}</td>
              </tr>
            ))}
          </tbody>
        </table>
        {!rows.length && <Empty>{patientGroup
          ? 'No medicines match this patient group. Edit a medicine to classify it, or choose All patient groups.'
          : hasRole('ADMIN', 'MANAGER')
            ? 'No medicines match. Add a medicine or import the catalogue using the actions above.'
            : 'No medicines match. Add one to start tracking stock.'}</Empty>}
      </div>
      {canRequest && (
        <section className="panel" style={{ marginTop: 16 }}>
          <div className="head">
            <h2>My restock requests</h2>
            <button className="btn ghost sm" disabled={refreshingRequests} onClick={async () => {
              setRefreshingRequests(true);
              try {
                await loadMyRequests();
              } catch (e) {
                setRequestLoadErr(errMsg(e));
              } finally {
                setRefreshingRequests(false);
              }
            }}>{refreshingRequests ? 'Refreshing...' : 'Refresh'}</button>
          </div>
          {requestLoadErr && <div className="alert err">{requestLoadErr}</div>}
          {myRequests.length ? (
            <div className="scroll">
              <table className="tbl">
                <thead><tr><th>Medicine</th><th className="num">Units</th><th>Patient group / age</th><th>Requested by</th><th>Requested</th><th>Mobile</th><th>Notes</th><th>Status</th><th>Action</th></tr></thead>
                <tbody>
                  {myRequests.map((item) => (
                    <tr key={item.id}>
                      <td><b>{item.medicineName}</b></td><td className="num">{item.requestedUnits}</td>
                      <td>{stockRequestPatientRange(item)}</td>
                      <td>{item.requestedBy}</td><td>{dateTime(item.requestedAt)}</td>
                      <td>{item.mobileNo || '—'}</td>
                      <td>{item.notes || item.adminNote || '—'}</td>
                      <td><span className={`badge ${item.status}`}>{stockRequestStatusLabel(item.status)}</span></td>
                      <td>{item.status === 'OPEN' ? 'Awaiting admin' : item.status === 'ORDERED'
                        ? `Order placed${item.updatedBy ? ` by ${item.updatedBy}` : ''}`
                        : item.status === 'FULFILLED' ? `Received${item.updatedBy ? ` by ${item.updatedBy}` : ''}`
                          : item.status === 'REJECTED' ? `Rejected${item.updatedBy ? ` by ${item.updatedBy}` : ''}` : '—'}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          ) : !requestLoadErr && <Empty>You have no restock requests.</Empty>}
        </section>
      )}

      {form && (
        <Modal title={form.id ? 'Edit medicine' : 'Add medicine'} onClose={() => {
          setForm(null);
          if (stockRequestReturn) {
            navigate('/purchases', { state: { stockRequest: stockRequestReturn } });
            setStockRequestReturn(null);
          }
        }}>
          {err && <div className="alert err">{err}</div>}
          {stockRequestReturn && <div className="alert">
            This medicine was requested for restock. Confirm its catalogue details and units per pack; after saving, you will return to Purchases to enter the received packs, batch, and MRP.
          </div>}
          <form className="form" onSubmit={save}>
            <Field label="Brand name"><input required value={form.brandName} onChange={set('brandName')} /></Field>
            <Field label="Salt / generic name (active ingredient)">
              <input value={form.genericName || ''} onChange={set('genericName')} />
              <small style={{ color: 'var(--muted)' }}>The ingredient in the medicine, not its brand name; optional. Example: paracetamol.</small>
            </Field>
            <Field label="Manufacturer"><input value={form.manufacturer || ''} onChange={set('manufacturer')} /></Field>
            <Field label="Dosage form"><input value={form.dosageForm || ''} onChange={set('dosageForm')} /></Field>
            <Field label="Patient group (optional)">
              <select value={form.patientGroup || ''} onChange={set('patientGroup')}>
                <option value="">Not specified</option><option value="PEDIATRIC">Pediatric</option><option value="ADULT">Adult</option><option value="BOTH">Both</option>
              </select>
            </Field>
            <Field label="Units per pack"><input type="number" min="1" required value={form.unitsPerPack} onChange={set('unitsPerPack')} /></Field>
            <Field label="HSN code"><input value={form.hsnCode || ''} onChange={set('hsnCode')} /></Field>
            <Field label="GST %"><select value={Number(form.gstPercent)} onChange={set('gstPercent')}>{[0, 5, 12, 18, 28].map((g) => <option key={g} value={g}>{g}</option>)}</select></Field>
            <Field label="Schedule">
              <select value={form.schedule} onChange={set('schedule')}>
                {['OTC', 'G', 'H', 'H1', 'X', 'NDPS'].map((s) => (
                  <option key={s} value={s}>{s === 'OTC' ? 'Available (OTC)' : s}</option>
                ))}
              </select>
            </Field>
            <Field label="Storage">
              <select value={form.storage || 'ROOM'} onChange={set('storage')}><option value="ROOM">Room temperature</option><option value="COLD">Cold chain (2 to 8 C)</option><option value="PROTECT_LIGHT">Protect from light</option></select>
            </Field>
            <Field label="Reorder level (units)"><input type="number" min="0" value={form.reorderLevel} onChange={set('reorderLevel')} /></Field>
            <Field label="Barcode" full><input value={form.barcode || ''} onChange={set('barcode')} /></Field>
            <div className="full">
              <div className="row" style={{ justifyContent: 'space-between' }}>
                <b>Dosing rules (reference only)</b>
                <button type="button" className="btn ghost sm" onClick={addDosingRule}>Add rule</button>
              </div>
              <small style={{ color: 'var(--muted)' }}>These values are stored for pharmacist review only. The app does not calculate or recommend patient doses.</small>
              {(form.dosingRules || []).map((rule, index) => (
                <div className="panel" style={{ marginTop: 10 }} key={rule.id || index}>
                  <div className="row" style={{ justifyContent: 'space-between' }}>
                    <b>Rule {index + 1}</b>
                    <button type="button" className="link" onClick={() => removeDosingRule(index)}>Remove</button>
                  </div>
                  <div className="form" style={{ marginTop: 10 }}>
                    <Field label="Group"><select value={rule.group || 'PEDIATRIC'} onChange={(e) => updateDosingRule(index, 'group', e.target.value)}><option value="PEDIATRIC">Pediatric</option><option value="ADULT">Adult</option><option value="BOTH">Both</option></select></Field>
                    <Field label="Dose type"><select value={rule.doseType || 'WEIGHT_BASED'} onChange={(e) => updateDosingRule(index, 'doseType', e.target.value)}><option value="FIXED">Fixed</option><option value="WEIGHT_BASED">Weight based</option></select></Field>
                    <Field label="Min age (months)"><input type="number" min="0" value={rule.minAgeMonths ?? ''} onChange={(e) => updateDosingRule(index, 'minAgeMonths', e.target.value)} /></Field>
                    <Field label="Max age (months)"><input type="number" min="0" value={rule.maxAgeMonths ?? ''} onChange={(e) => updateDosingRule(index, 'maxAgeMonths', e.target.value)} /></Field>
                    <Field label="Min weight (kg)"><input type="number" min="0" step="0.1" value={rule.minWeightKg ?? ''} onChange={(e) => updateDosingRule(index, 'minWeightKg', e.target.value)} /></Field>
                    <Field label="Max weight (kg)"><input type="number" min="0" step="0.1" value={rule.maxWeightKg ?? ''} onChange={(e) => updateDosingRule(index, 'maxWeightKg', e.target.value)} /></Field>
                    <Field label="Dose (mg/kg)"><input type="number" min="0" step="0.01" value={rule.doseMgPerKg ?? ''} onChange={(e) => updateDosingRule(index, 'doseMgPerKg', e.target.value)} /></Field>
                    <Field label="Fixed dose (mg)"><input type="number" min="0" step="0.01" value={rule.fixedDoseMg ?? ''} onChange={(e) => updateDosingRule(index, 'fixedDoseMg', e.target.value)} /></Field>
                    <Field label="Max daily dose (mg)"><input type="number" min="0" step="0.01" value={rule.maxDailyDoseMg ?? ''} onChange={(e) => updateDosingRule(index, 'maxDailyDoseMg', e.target.value)} /></Field>
                    <Field label="Times per day"><input type="number" min="1" value={rule.timesPerDay ?? ''} onChange={(e) => updateDosingRule(index, 'timesPerDay', e.target.value)} /></Field>
                  </div>
                </div>
              ))}
            </div>
            <div className="full row"><button className="btn">{stockRequestReturn ? 'Save and continue to stock entry' : 'Save medicine'}</button></div>
          </form>
        </Modal>
      )}
      {requestOpen && (
        <Modal title="Request stock or a new medicine" onClose={() => setRequestOpen(false)}>
          {requestErr && <div className="alert err">{requestErr}</div>}
          <form className="form" onSubmit={submitRequest}>
            <Field label="Choose a medicine already in the catalogue" full>
              <select value={request.medicineId} onChange={(e) => {
                const selected = rows.find((m) => m.id === e.target.value);
                setRequest({ ...request, medicineId: selected?.id || '', medicineName: selected?.brandName || '' });
              }}>
                <option value="">Not listed — enter a new medicine name</option>
                {rows.map((m) => <option key={m.id} value={m.id}>{m.brandName}</option>)}
              </select>
            </Field>
            <Field label="Medicine name" full>
              <input required maxLength="150" value={request.medicineName} readOnly={Boolean(request.medicineId)}
                onChange={(e) => setRequest({ ...request, medicineName: e.target.value })} />
            </Field>
            <Field label="Mobile number for availability SMS" full>
              <input type="tel" required maxLength="24" pattern="[+0-9() .-]{8,24}"
                title="Enter a valid mobile number, including country code if needed."
                placeholder="e.g. 98765 43210 or +91 98765 43210"
                value={request.mobileNo}
                onChange={(e) => setRequest({ ...request, mobileNo: e.target.value })} />
            </Field>
            <Field label="Quantity requested (units)">
              <input type="number" min="1" max="100000" required value={request.requestedUnits}
                onChange={(e) => setRequest({ ...request, requestedUnits: e.target.value })} />
            </Field>
            <Field label="Intended patient group (optional)">
              <select value={request.patientGroup} onChange={(e) => setRequest({ ...request, patientGroup: e.target.value })}>
                <option value="">Not specified</option>
                <option value="PEDIATRIC">Pediatric</option>
                <option value="ADULT">Adult</option>
                <option value="BOTH">Both / any age group</option>
              </select>
            </Field>
            <div className="full">
              <Field label="Typical age range (years, optional)">
                <div className="row stock-request-age-range">
                  <input aria-label="Minimum age in years" type="number" min="0" max="120" step="1"
                    placeholder="Min age" value={request.minAgeYears}
                    onChange={(e) => setRequest({ ...request, minAgeYears: e.target.value })} />
                  <span>to</span>
                  <input aria-label="Maximum age in years" type="number" min="0" max="120" step="1"
                    placeholder="Max age" value={request.maxAgeYears}
                    onChange={(e) => setRequest({ ...request, maxAgeYears: e.target.value })} />
                </div>
              </Field>
            </div>
            <Field label="Reason / notes">
              <input maxLength="500" value={request.notes} onChange={(e) => setRequest({ ...request, notes: e.target.value })} />
            </Field>
            <div className="full">
              <small style={{ color: 'var(--muted)' }}>The mobile number is used only to send an availability SMS when Admin marks the request received. These optional details describe the intended stock range, not a specific patient. Do not enter patient names or other identifying details. This sends a request to Admin; it does not add stock. Admin records the supplier invoice under Purchases when stock arrives.</small>
            </div>
            <div className="full"><button className="btn" disabled={requesting}>{requesting ? 'Sending...' : 'Send request to Admin'}</button></div>
          </form>
        </Modal>
      )}
    </>
  );
}

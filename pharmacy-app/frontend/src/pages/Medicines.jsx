import { useCallback, useEffect, useRef, useState } from 'react';
import api, { errMsg } from '../api';
import { useAuth } from '../auth';
import { dateTime, stockRequestStatusLabel } from '../fmt';
import { Empty, Field, Modal, ScheduleBadge } from '../components/ui';

const blank = { brandName: '', genericName: '', manufacturer: '', dosageForm: 'Tablet', unitsPerPack: 10, hsnCode: '', gstPercent: 12, schedule: 'OTC', storage: 'ROOM', reorderLevel: 0, barcode: '', patientGroup: '', dosingRules: [] };

export default function Medicines() {
  const { hasRole } = useAuth();
  const canEdit = hasRole('ADMIN', 'MANAGER', 'PHARMACIST');
  const [rows, setRows] = useState([]);
  const [q, setQ] = useState('');
  const [patientGroup, setPatientGroup] = useState('');
  const [form, setForm] = useState(null);
  const [err, setErr] = useState('');
  const [importing, setImporting] = useState(false);
  const [importResult, setImportResult] = useState(null);
  const [requestOpen, setRequestOpen] = useState(false);
  const [request, setRequest] = useState({ medicineId: '', medicineName: '', requestedUnits: 1, notes: '' });
  const [requestErr, setRequestErr] = useState('');
  const [requestLoadErr, setRequestLoadErr] = useState('');
  const [myRequests, setMyRequests] = useState([]);
  const [refreshingRequests, setRefreshingRequests] = useState(false);
  const [requesting, setRequesting] = useState(false);
  const importInput = useRef(null);
  const medicineListSeq = useRef(0);
  const isAdmin = hasRole('ADMIN');
  const canRequest = hasRole('ADMIN', 'MANAGER', 'PHARMACIST', 'CASHIER', 'STOREKEEPER');

  const load = () => {
    const sequence = ++medicineListSeq.current;
    return api.get('/medicines', { params: { q, patientGroup: patientGroup || undefined } })
      .then((r) => { if (sequence === medicineListSeq.current) setRows(r.data); });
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
      form.id ? await api.put(`/medicines/${form.id}`, body) : await api.post('/medicines', body);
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
      requestedUnits: 1,
      notes: '',
    });
    setRequestErr('');
    setRequestOpen(true);
  };
  const submitRequest = async (e) => {
    e.preventDefault();
    setRequestErr('');
    setRequesting(true);
    try {
      await api.post('/stock-requests', { ...request, requestedUnits: Number(request.requestedUnits) });
      setRequestOpen(false);
      loadMyRequests().catch((e) => setRequestLoadErr(`Request sent, but the list could not refresh: ${errMsg(e)}`));
    } catch (e) {
      setRequestErr(errMsg(e));
    } finally {
      setRequesting(false);
    }
  };

  const downloadTemplate = async () => {
    setErr('');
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
      setErr(errMsg(e));
    }
  };

  const importExcel = async (e) => {
    const file = e.target.files?.[0];
    e.target.value = '';
    if (!file) return;
    setErr('');
    setImportResult(null);
    setImporting(true);
    const data = new FormData();
    data.append('file', file);
    try {
      const { data: result } = await api.post('/medicines/import', data);
      setImportResult(result);
      load().catch((x) => setErr(`Import finished, but the medicine list could not refresh: ${errMsg(x)}`));
    } catch (x) {
      setErr(errMsg(x));
    } finally {
      setImporting(false);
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
          {isAdmin && (
            <>
              <button className="btn ghost" onClick={downloadTemplate} disabled={importing}>Download Excel template</button>
              <button className="btn" onClick={() => importInput.current?.click()} disabled={importing}>
                {importing ? 'Importing...' : 'Import Excel'}
              </button>
              <input ref={importInput} type="file" accept=".xlsx,.xls" hidden onChange={importExcel} />
            </>
          )}
          {canEdit && <button className="btn" onClick={() => { setErr(''); setForm(blank); }}>Add medicine</button>}
          {canRequest && <button className="btn ghost" onClick={openRequest}>Request stock / medicine</button>}
        </div>
      </div>
      {err && !form && <div className="alert err">{err}</div>}
      {isAdmin && <div className="import-help">Download the template and fill one medicine per row (up to 500). Brand name, units per pack, GST, and schedule are required. Use Purchases for supplier, batch, expiry, MRP, and stock.</div>}
      {importResult && (
        <div className={`alert ${importResult.rejected ? 'warn' : 'ok'}`}>
          <b>Imported {importResult.imported}; rejected {importResult.rejected}.</b>
          {!!importResult.errors?.length && (
            <ul className="import-errors">{importResult.errors.map((message, index) => <li key={index}>{message}</li>)}</ul>
          )}
        </div>
      )}
      <div className="scroll">
        <table className="tbl">
          <thead><tr><th>Brand</th><th>Salt / generic</th><th>Patient group</th><th>Schedule</th><th className="num">Units/pack</th><th className="num">GST %</th><th>HSN</th><th className="num">Reorder at</th><th /></tr></thead>
          <tbody>
            {rows.map((m) => (
              <tr key={m.id}>
                <td><b>{m.brandName}</b><br /><small style={{ color: 'var(--muted)' }}>{m.manufacturer}</small></td>
                <td>{m.genericName}</td><td>{m.patientGroup || 'Not set'}</td><td><ScheduleBadge value={m.schedule} /></td>
                <td className="num">{m.unitsPerPack}</td><td className="num">{Number(m.gstPercent)}</td><td>{m.hsnCode}</td><td className="num">{m.reorderLevel}</td>
                <td>{canEdit && <button className="link" onClick={() => { setErr(''); setForm({ ...m }); }}>Edit</button>}</td>
              </tr>
            ))}
          </tbody>
        </table>
        {!rows.length && <Empty>{patientGroup
          ? 'No medicines match this patient group. Edit a medicine to classify it, or choose All patient groups.'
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
                <thead><tr><th>Medicine</th><th className="num">Units</th><th>Requested by</th><th>Requested</th><th>Notes</th><th>Status</th><th>Action</th></tr></thead>
                <tbody>
                  {myRequests.map((item) => (
                    <tr key={item.id}>
                      <td><b>{item.medicineName}</b></td><td className="num">{item.requestedUnits}</td>
                      <td>{item.requestedBy}</td><td>{dateTime(item.requestedAt)}</td>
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
        <Modal title={form.id ? 'Edit medicine' : 'Add medicine'} onClose={() => setForm(null)}>
          {err && <div className="alert err">{err}</div>}
          <form className="form" onSubmit={save}>
            <Field label="Brand name"><input required value={form.brandName} onChange={set('brandName')} /></Field>
            <Field label="Salt / generic name"><input value={form.genericName || ''} onChange={set('genericName')} /></Field>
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
              <select value={form.schedule} onChange={set('schedule')}>{['OTC', 'G', 'H', 'H1', 'X', 'NDPS'].map((s) => <option key={s}>{s}</option>)}</select>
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
            <div className="full row"><button className="btn">Save medicine</button></div>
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
            <Field label="Quantity requested (units)">
              <input type="number" min="1" max="100000" required value={request.requestedUnits}
                onChange={(e) => setRequest({ ...request, requestedUnits: e.target.value })} />
            </Field>
            <Field label="Reason / notes">
              <input maxLength="500" value={request.notes} onChange={(e) => setRequest({ ...request, notes: e.target.value })} />
            </Field>
            <div className="full">
              <small style={{ color: 'var(--muted)' }}>This sends a request to Admin; it does not add stock. Admin records the supplier invoice under Purchases when stock arrives.</small>
            </div>
            <div className="full"><button className="btn" disabled={requesting}>{requesting ? 'Sending...' : 'Send request to Admin'}</button></div>
          </form>
        </Modal>
      )}
    </>
  );
}

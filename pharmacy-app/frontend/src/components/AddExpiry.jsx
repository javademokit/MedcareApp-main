import { useState } from 'react';
import api, { errMsg } from '../api';
import { Field, Modal } from './ui';

const today = () => {
  const now = new Date();
  return `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}-${String(now.getDate()).padStart(2, '0')}`;
};

/** Shown when a medicine without an expiry date is picked for a bill. It goes on the bill only after the pack was checked. */
export default function AddExpiry({ medicine, onClose, onSaved }) {
  const [batchId, setBatchId] = useState(medicine.noExpiry[0].batchId);
  const [expiryDate, setExpiryDate] = useState('');
  const [saving, setSaving] = useState(false);
  const [saved, setSaved] = useState(false);
  const [error, setError] = useState('');
  const batch = medicine.noExpiry.find((item) => item.batchId === batchId);
  const expired = expiryDate && expiryDate <= today();

  const save = async (event) => {
    event.preventDefault();
    event.stopPropagation();
    setSaving(true);
    setError('');
    try {
      if (!saved) await api.patch(`/inventory/batches/${batchId}/expiry`, { expiryDate });
      setSaved(true);
      if (expired) { onClose(); return; }
      const { data } = await api.get(`/sales/lookup/${encodeURIComponent(medicine.medicineId)}`);
      onSaved(data);
    } catch (e) {
      setError(errMsg(e));
      setSaving(false);
    }
  };

  return (
    <Modal title="No expiry date" onClose={onClose}>
      <form onSubmit={save} className="stack">
        <div className="alert warn"><b>{medicine.brandName}</b> has no expiry date, because it was not on the supplier bill. Check the medicine pack and enter the expiry.</div>
        {medicine.noExpiry.length > 1 ? (
          <Field label="Batch on the pack"><select value={batchId} disabled={saved} onChange={(e) => setBatchId(e.target.value)}>
            {medicine.noExpiry.map((item) => <option key={item.batchId} value={item.batchId}>{item.batchNo}</option>)}
          </select></Field>
        ) : <p>Batch: <b>{batch.batchNo}</b> (check that the pack shows the same batch)</p>}
        <Field label="Expiry date on the pack"><input type="date" autoFocus required disabled={saved} value={expiryDate} onChange={(e) => setExpiryDate(e.target.value)} /></Field>
        <p className="import-help">If the pack shows only month and year, pick the last day of that month.</p>
        {expired && <div className="alert err" role="alert">This medicine is expired. Do not sell it. It will not be added to the bill.</div>}
        {error && <div className="alert err" role="alert">{error}</div>}
        <div className="edit-bill-actions">
          <button className="btn" disabled={saving}>{saving ? 'Saving…' : expired ? 'Save as expired' : 'Save and add to bill'}</button>
          <button type="button" className="btn ghost" disabled={saving} onClick={onClose}>Cancel</button>
        </div>
      </form>
    </Modal>
  );
}

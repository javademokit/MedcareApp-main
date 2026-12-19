import { useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import api, { errMsg } from '../api';
import { Field } from '../components/ui';
import Avatar, { imageToAvatarDataUrl } from '../components/Avatar';

const blank = { username: '', fullName: '', password: '', confirmPassword: '', role: 'PHARMACIST', pharmacistRegNo: '', branchId: '', profilePhoto: '' };

export default function CreateUser({ embedded = false, onCreated }) {
  const navigate = useNavigate();
  const [form, setForm] = useState(blank);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [success, setSuccess] = useState('');
  const [branches, setBranches] = useState([]);
  const [loadingBranches, setLoadingBranches] = useState(true);

  useEffect(() => {
    api.get('/branches')
      .then(({ data }) => {
        setBranches(data);
        const selectedBranchId = localStorage.getItem('selectedBranchId');
        const selectedBranch = data.find((branch) => branch.id === selectedBranchId) || data[0];
        setForm((current) => ({
          ...current,
          branchId: selectedBranch?.id || '',
          pharmacistRegNo: selectedBranch?.pharmacistRegNo || '',
        }));
      })
      .catch((e) => setError(errMsg(e)))
      .finally(() => setLoadingBranches(false));
  }, []);

  const choosePhoto = async (event) => {
    const file = event.target.files?.[0];
    event.target.value = '';
    if (!file) return;
    try {
      setError('');
      setForm((current) => ({ ...current, profilePhoto: '' }));
      const dataUrl = await imageToAvatarDataUrl(file);
      setForm((current) => ({ ...current, profilePhoto: dataUrl }));
    } catch (x) {
      setError(x.message);
    }
  };

  const createUser = async (e) => {
    e.preventDefault();
    setError('');
    setSuccess('');
    if (form.password !== form.confirmPassword) {
      setError('Passwords do not match.');
      return;
    }
    setBusy(true);
    try {
      const { confirmPassword, ...request } = form;
      await api.post('/users', request);
      if (onCreated) {
        await onCreated();
        setSuccess(`Login account "${request.username}" created.`);
        const selectedBranch = branches.find((branch) => branch.id === form.branchId);
        setForm({
          ...blank,
          branchId: form.branchId,
          pharmacistRegNo: selectedBranch?.pharmacistRegNo || '',
        });
      } else {
        navigate('/users', { replace: true });
      }
    } catch (x) {
      setError(errMsg(x));
    } finally {
      setBusy(false);
    }
  };

  return (
    <>
      {!embedded && (
        <div className="head">
          <div>
            <h1>Create account</h1>
            <p className="import-help">Create an Admin or Pharmacist account. Pharmacy staff cannot self-register.</p>
          </div>
        </div>
      )}
      <section className={`panel user-account-form-panel${embedded ? ' embedded' : ''}`} aria-labelledby="create-user-heading">
        {embedded && (
          <div className="user-account-form-heading">
            <div className="user-tab-step">2</div>
            <div>
              <h2 id="create-user-heading">Create login account</h2>
              <p className="import-help">Create a pharmacist or admin login and link it to a branch.</p>
            </div>
          </div>
        )}
        {error && <div className="alert err">{error}</div>}
        {success && <div className="alert ok" role="status">{success}</div>}
        <form className="form" onSubmit={createUser}>
          <Field label="Profile picture (optional)">
            <div className="row" style={{ alignItems: 'center', gap: 12 }}>
              <Avatar src={form.profilePhoto} name={form.fullName} size={56} />
              <input type="file" accept="image/png,image/jpeg,image/webp" onChange={choosePhoto} />
              {form.profilePhoto && (
                <button type="button" className="btn ghost sm" onClick={() => setForm({ ...form, profilePhoto: '' })}>Remove</button>
              )}
            </div>
            <small>If you skip this, a default avatar is used.</small>
          </Field>
          <Field label="Full name">
            <input required maxLength="120" value={form.fullName} onChange={(e) => setForm({ ...form, fullName: e.target.value })} />
          </Field>
          <Field label="Username">
            <input required minLength="3" maxLength="50" autoComplete="username"
              value={form.username} onChange={(e) => setForm({ ...form, username: e.target.value })} />
            <small>Use letters, numbers, dots, underscores, or hyphens.</small>
          </Field>
          <Field label="Role">
            <select value={form.role} onChange={(e) => setForm({ ...form, role: e.target.value })}>
              <option value="PHARMACIST">Pharmacist</option>
              <option value="ADMIN">Admin</option>
            </select>
          </Field>
          <Field label="Branch">
            <select required value={form.branchId} onChange={(e) => {
              const branchId = e.target.value;
              const branch = branches.find((item) => item.id === branchId);
              setForm({ ...form, branchId, pharmacistRegNo: branch?.pharmacistRegNo || '' });
            }}>
              <option value="">Select a branch</option>
              {branches.map((branch) => <option key={branch.id} value={branch.id}>{branch.branchName}</option>)}
            </select>
            {!loadingBranches && branches.length === 0 && <small>Create a branch before creating accounts.</small>}
          </Field>
          {form.role === 'PHARMACIST' ? (
            <Field label="Pharmacist registration number">
              <input required maxLength="100" value={form.pharmacistRegNo}
                onChange={(e) => setForm({ ...form, pharmacistRegNo: e.target.value })} />
              <small>Prefilled from the branch. Verify or edit it for this pharmacist.</small>
            </Field>
          ) : (
            <Field label="Branch pharmacist registration number">
              <input readOnly value={branches.find((branch) => branch.id === form.branchId)?.pharmacistRegNo || ''}
                placeholder="Set this in branch details" />
              <small>This branch registration is available for Admin accounts too.</small>
            </Field>
          )}
          <Field label="Password">
            <input required type="password" minLength="8" maxLength="100" autoComplete="new-password"
              value={form.password} onChange={(e) => setForm({ ...form, password: e.target.value })} />
          </Field>
          <Field label="Confirm password">
            <input required type="password" minLength="8" maxLength="100" autoComplete="new-password"
              value={form.confirmPassword} onChange={(e) => setForm({ ...form, confirmPassword: e.target.value })} />
          </Field>
          <div className="row full">
            <button className="btn" disabled={busy || loadingBranches || branches.length === 0 || !form.branchId}>
              {busy ? 'Creating...' : 'Create account'}
            </button>
            {!embedded && <button className="btn ghost" type="button" disabled={busy} onClick={() => navigate('/users')}>Cancel</button>}
          </div>
        </form>
      </section>
    </>
  );
}

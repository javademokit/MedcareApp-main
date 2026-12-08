import { useCallback, useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import api, { errMsg } from '../api';
import { useAuth } from '../auth';
import { Empty } from '../components/ui';
import { INVOICE_TERMS } from '../config';

const EMPTY_BRANCH = {
  branchName: '',
  pharmacyName: '',
  pharmacyAddress: '',
  drugLicenceNo: '',
  gstin: '',
};

export default function UserManagement() {
  const { hasRole } = useAuth();
  const navigate = useNavigate();
  const [users, setUsers] = useState([]);
  const [branches, setBranches] = useState([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [branchForm, setBranchForm] = useState(EMPTY_BRANCH);
  const [editingBranchId, setEditingBranchId] = useState(null);
  const [branchesLoading, setBranchesLoading] = useState(true);
  const [branchSaving, setBranchSaving] = useState(false);
  const [branchError, setBranchError] = useState('');
  const [branchSaved, setBranchSaved] = useState('');

  const loadUsers = useCallback(async () => {
    setError('');
    try {
      const { data } = await api.get('/users');
      setUsers(data);
    } catch (e) {
      setError(errMsg(e));
    } finally {
      setLoading(false);
    }
  }, []);

  const loadBranches = useCallback(async () => {
    setBranchError('');
    try {
      const { data } = await api.get('/branches');
      setBranches(data);
    } catch (e) {
      setBranchError(errMsg(e));
    } finally {
      setBranchesLoading(false);
    }
  }, []);

  useEffect(() => {
    loadUsers();
    loadBranches();
  }, [loadUsers, loadBranches]);

  const saveBranch = async (event) => {
    event.preventDefault();
    setBranchError('');
    setBranchSaved('');
    setBranchSaving(true);
    try {
      const { data } = editingBranchId
        ? await api.put(`/branches/${editingBranchId}`, branchForm)
        : await api.post('/branches', branchForm);
      setBranches((current) => editingBranchId
        ? current.map((branch) => branch.id === data.id ? data : branch)
        : [...current, data].sort((a, b) => a.branchName.localeCompare(b.branchName)));
      if (!localStorage.getItem('selectedBranchId')) {
        localStorage.setItem('selectedBranchId', data.id);
      }
      const firstBranch = branches.length === 0;
      setBranchForm(EMPTY_BRANCH);
      setEditingBranchId(null);
      setBranchSaved(`Branch "${data.branchName}" saved.`);
      if (firstBranch) window.location.reload();
    } catch (e) {
      setBranchError(errMsg(e));
    } finally {
      setBranchSaving(false);
    }
  };

  const editBranch = (branch) => {
    setEditingBranchId(branch.id);
    setBranchForm({
      branchName: branch.branchName,
      pharmacyName: branch.pharmacyName,
      pharmacyAddress: branch.pharmacyAddress,
      drugLicenceNo: branch.drugLicenceNo,
      gstin: branch.gstin,
    });
    setBranchSaved('');
    setBranchError('');
  };

  const cancelEdit = () => {
    setEditingBranchId(null);
    setBranchForm(EMPTY_BRANCH);
    setBranchSaved('');
    setBranchError('');
  };

  if (!hasRole('ADMIN')) return null;

  return (
    <>
      <div className="head">
        <div>
          <h1>User accounts</h1>
          <p className="import-help">Only Admins can create accounts. Pharmacy staff cannot self-register.</p>
        </div>
        <button className="btn" onClick={() => navigate('/users/create')}>Create account</button>
      </div>
      {error && <div className="alert err">{error}</div>}
      <section className="panel pharmacy-profile-settings" aria-labelledby="pharmacy-profile-heading">
        <div className="pharmacy-profile-heading">
          <div>
              <h2 id="pharmacy-profile-heading">Pharmacy branches</h2>
              <p className="import-help">Create each shop with its own pharmacy identity and drug licence. Stock, invoices, purchases, patients, and reports are branch-specific.</p>
          </div>
        </div>
        {branchError && <div className="alert err" role="alert">{branchError}</div>}
        <form className="form pharmacy-profile-form" onSubmit={saveBranch}>
              <label className="f">Branch name
                <input required maxLength={100} value={branchForm.branchName}
                  onChange={(e) => { setBranchSaved(''); setBranchForm({ ...branchForm, branchName: e.target.value }); }} />
              </label>
              <label className="f">Pharmacy name
                <input required maxLength={150} value={branchForm.pharmacyName}
                  onChange={(e) => { setBranchSaved(''); setBranchForm({ ...branchForm, pharmacyName: e.target.value }); }} />
            </label>
            <label className="f">Pharmacy DL no.
                <input required maxLength={30} value={branchForm.drugLicenceNo}
                  onChange={(e) => { setBranchSaved(''); setBranchForm({ ...branchForm, drugLicenceNo: e.target.value }); }} />
            </label>
            <label className="f full">Pharmacy address
                <textarea required maxLength={500} rows={2} value={branchForm.pharmacyAddress}
                  onChange={(e) => { setBranchSaved(''); setBranchForm({ ...branchForm, pharmacyAddress: e.target.value }); }} />
            </label>
            <label className="f">GST registration no. (GSTIN)
                <input required maxLength={15} value={branchForm.gstin}
                  onChange={(e) => { setBranchSaved(''); setBranchForm({ ...branchForm, gstin: e.target.value }); }} />
            </label>
            <div className="row full">
                <button className="btn" type="submit" disabled={branchSaving}>
                  {branchSaving ? 'Saving...' : editingBranchId ? 'Save branch' : 'Create branch'}
              </button>
                {editingBranchId && <button className="btn ghost" type="button" onClick={cancelEdit}>Cancel edit</button>}
                {branchSaved && <span className="alert ok pharmacy-profile-status" role="status">{branchSaved}</span>}
            </div>
            </form>
        <div className="pharmacy-profile-terms">
          <h3>Terms and conditions on printed bills</h3>
          <ol>{INVOICE_TERMS.map((term) => <li key={term}>{term}</li>)}</ol>
        </div>
        <div className="pharmacy-profile-list">
          <h3>Branch list</h3>
          {branchesLoading ? <div className="empty">Loading branches...</div> : branches.length ? (
            <div className="scroll">
              <table className="tbl">
                <thead>
                  <tr><th>Branch</th><th>Pharmacy name</th><th>Address</th><th>Drug licence no.</th><th>GSTIN</th><th>Actions</th></tr>
                </thead>
                <tbody>
                  {branches.map((branch) => (
                    <tr key={branch.id}>
                      <td>{branch.branchName}</td>
                      <td>{branch.pharmacyName}</td>
                      <td>{branch.pharmacyAddress}</td>
                      <td>{branch.drugLicenceNo}</td>
                      <td>{branch.gstin}</td>
                      <td><button className="btn ghost sm" type="button" onClick={() => editBranch(branch)}>Edit</button></td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          ) : <Empty>No branches created yet.</Empty>}
        </div>
      </section>
      {loading ? <div className="empty">Loading user accounts...</div> : users.length ? (
        <div className="scroll">
          <table className="tbl">
            <thead><tr><th>Full name</th><th>Username</th><th>Role</th><th>Branch</th><th>Pharmacist registration</th><th>Status</th></tr></thead>
            <tbody>
              {users.map((user) => (
                <tr key={user.id}>
                  <td>{user.fullName}</td>
                  <td>{user.username}</td>
                  <td>{(user.roles || []).join(', ')}</td>
                  <td>{user.branchName || '—'}</td>
                  <td>{user.pharmacistRegNo || '—'}</td>
                  <td><span className={`badge ${user.active ? 'ACTIVE' : 'REJECTED'}`}>{user.active ? 'Active' : 'Inactive'}</span></td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      ) : !error && <Empty>No user accounts found.</Empty>}
    </>
  );
}

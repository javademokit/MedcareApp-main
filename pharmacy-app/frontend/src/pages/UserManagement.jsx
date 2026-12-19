import { useCallback, useEffect, useState } from 'react';
import api, { errMsg } from '../api';
import { useAuth } from '../auth';
import { Empty } from '../components/ui';
import { INVOICE_TERMS } from '../config';
import CreateUser from './CreateUser';
import Avatar from '../components/Avatar';

const EMPTY_BRANCH = {
  branchName: '',
  pharmacyName: '',
  email: '',
  pharmacyAddress: '',
  drugLicenceNo: '',
  pharmacistRegNo: '',
  gstin: '',
  panCardNo: '',
};

export default function UserManagement() {
  const { hasRole, user: currentUser } = useAuth();
  const [users, setUsers] = useState([]);
  const [branches, setBranches] = useState([]);
  const [activeTab, setActiveTab] = useState('branch');
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [branchForm, setBranchForm] = useState(EMPTY_BRANCH);
  const [editingBranchId, setEditingBranchId] = useState(null);
  const [branchesLoading, setBranchesLoading] = useState(true);
  const [branchSaving, setBranchSaving] = useState(false);
  const [branchError, setBranchError] = useState('');
  const [branchSaved, setBranchSaved] = useState('');
  const [editingUserId, setEditingUserId] = useState('');
  const [roleDraft, setRoleDraft] = useState('PHARMACIST');
  const [regNoDraft, setRegNoDraft] = useState('');
  const [busyUserId, setBusyUserId] = useState('');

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
    const request = { ...branchForm, email: branchForm.email.trim() || null };
    try {
      const { data } = editingBranchId
        ? await api.put(`/branches/${editingBranchId}`, request)
        : await api.post('/branches', request);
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
      email: branch.email || '',
      pharmacyAddress: branch.pharmacyAddress,
      drugLicenceNo: branch.drugLicenceNo,
      pharmacistRegNo: branch.pharmacistRegNo || '',
      gstin: branch.gstin,
      panCardNo: branch.panCardNo || '',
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

  const beginRoleEdit = (user) => {
    setEditingUserId(user.id);
    setRoleDraft(user.roles?.includes('PHARMACIST') ? 'PHARMACIST' : 'ADMIN');
    setRegNoDraft(user.pharmacistRegNo
      || branches.find((branch) => branch.id === user.branchId)?.pharmacistRegNo
      || '');
    setError('');
  };

  const saveUserRole = async (user) => {
    setBusyUserId(user.id);
    setError('');
    try {
      const { data } = await api.patch(`/users/${user.id}/role`, {
        role: roleDraft,
        pharmacistRegNo: roleDraft === 'PHARMACIST' ? regNoDraft.trim() : null,
      });
      setUsers((current) => current.map((item) => item.id === data.id ? data : item));
      setEditingUserId('');
    } catch (e) {
      setError(errMsg(e));
    } finally {
      setBusyUserId('');
    }
  };

  const toggleUserActive = async (user) => {
    const nextActive = !user.active;
    if (!nextActive && !window.confirm(`Deactivate ${user.fullName}'s account? They will no longer be able to sign in.`)) return;
    setBusyUserId(user.id);
    setError('');
    try {
      const { data } = await api.patch(`/users/${user.id}/active`, { active: nextActive });
      setUsers((current) => current.map((item) => item.id === data.id ? data : item));
    } catch (e) {
      setError(errMsg(e));
    } finally {
      setBusyUserId('');
    }
  };

  if (!hasRole('ADMIN')) return null;

  return (
    <>
      <div className="head">
        <div>
          <h1>Users & roles</h1>
          <p className="import-help">Set up pharmacy branches, then create branch-linked login accounts.</p>
        </div>
      </div>
      {error && <div className="alert err">{error}</div>}
      <div className="tabs user-management-tabs" role="tablist" aria-label="User account setup">
        <button type="button" role="tab" id="branch-tab" aria-selected={activeTab === 'branch'}
          aria-controls="branch-panel" className={activeTab === 'branch' ? 'on' : ''}
          onClick={() => setActiveTab('branch')}>
          <span className="user-tab-step">1</span>
          <span><strong>Create branch</strong><small>Shop identity and contact</small></span>
        </button>
        <button type="button" role="tab" id="account-tab" aria-selected={activeTab === 'account'}
          aria-controls="account-panel" className={activeTab === 'account' ? 'on' : ''}
          onClick={() => setActiveTab('account')}>
          <span className="user-tab-step">2</span>
          <span><strong>Create login account</strong><small>Assign staff to a branch</small></span>
        </button>
      </div>

      {activeTab === 'branch' ? (
        <div id="branch-panel" role="tabpanel" aria-labelledby="branch-tab" className="user-management-panel">
          <section className="panel pharmacy-profile-settings" aria-labelledby="pharmacy-profile-heading">
          <div className="pharmacy-profile-heading">
            <div>
              <h2 id="pharmacy-profile-heading">Branch details</h2>
              <p className="import-help">Each shop has its own pharmacy identity, licence, and contact email. Invoices and stock remain branch-specific.</p>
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
            <label className="f">Branch email
              <input type="email" maxLength={254} value={branchForm.email}
                placeholder="branch@example.com"
                onChange={(e) => { setBranchSaved(''); setBranchForm({ ...branchForm, email: e.target.value }); }} />
            </label>
            <label className="f">Pharmacy DL no.
                <input required maxLength={30} value={branchForm.drugLicenceNo}
                  onChange={(e) => { setBranchSaved(''); setBranchForm({ ...branchForm, drugLicenceNo: e.target.value }); }} />
            </label>
            <label className="f">Pharmacist registration no.
              <input required maxLength={100} value={branchForm.pharmacistRegNo}
                onChange={(e) => { setBranchSaved(''); setBranchForm({ ...branchForm, pharmacistRegNo: e.target.value }); }} />
            </label>
            <label className="f full">Pharmacy address
                <textarea required maxLength={500} rows={2} value={branchForm.pharmacyAddress}
                  onChange={(e) => { setBranchSaved(''); setBranchForm({ ...branchForm, pharmacyAddress: e.target.value }); }} />
            </label>
            <label className="f">GST registration no. (GSTIN)
                <input required maxLength={15} value={branchForm.gstin}
                  onChange={(e) => { setBranchSaved(''); setBranchForm({ ...branchForm, gstin: e.target.value }); }} />
            </label>
            <label className="f">PAN Card No. (optional)
              <input maxLength={10} pattern="[A-Za-z]{5}[0-9]{4}[A-Za-z]" value={branchForm.panCardNo}
                placeholder="ABCDE1234F"
                onChange={(e) => { setBranchSaved(''); setBranchForm({ ...branchForm, panCardNo: e.target.value.toUpperCase() }); }} />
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
          </section>
          <section className="panel pharmacy-profile-list">
          <div className="section-heading">
            <div>
              <h2>Branch list</h2>
              <p className="import-help">Edit contact and licence details for any active shop.</p>
            </div>
            <span className="user-count">{branches.length} {branches.length === 1 ? 'branch' : 'branches'}</span>
          </div>
          {branchesLoading ? <div className="empty">Loading branches...</div> : branches.length ? (
            <div className="scroll">
              <table className="tbl">
                <thead>
                  <tr><th>Branch</th><th>Pharmacy name</th><th>Email</th><th>Address</th><th>Drug licence no.</th><th>Pharmacist registration</th><th>GSTIN</th><th>PAN Card No.</th><th>Actions</th></tr>
                </thead>
                <tbody>
                  {branches.map((branch) => (
                    <tr key={branch.id}>
                      <td>{branch.branchName}</td>
                      <td>{branch.pharmacyName || <span className="cell-missing">Not added</span>}</td>
                      <td>{branch.email || '—'}</td>
                      <td>{branch.pharmacyAddress || <span className="cell-missing">Not added</span>}</td>
                      <td>{branch.drugLicenceNo || <span className="cell-missing">Not added</span>}</td>
                      <td>{branch.pharmacistRegNo || '—'}</td>
                      <td>{branch.gstin || <button type="button" className="link cell-missing" onClick={() => editBranch(branch)}>Add GSTIN</button>}</td>
                      <td>{branch.panCardNo || '—'}</td>
                      <td><button className="btn ghost sm" type="button" onClick={() => editBranch(branch)}>Edit</button></td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          ) : <Empty>No branches created yet.</Empty>}
          </section>
        </div>
      ) : (
        <div id="account-panel" role="tabpanel" aria-labelledby="account-tab" className="user-management-panel">
          <CreateUser embedded onCreated={loadUsers} />
          <section className="panel pharmacy-profile-list">
          <div className="section-heading">
            <div>
              <h2>Login accounts</h2>
              <p className="import-help">Manage account status and assign Admin or Pharmacist roles. At least one active Admin must remain.</p>
            </div>
            <span className="user-count">{users.length} {users.length === 1 ? 'account' : 'accounts'}</span>
          </div>
          {loading ? <div className="empty">Loading user accounts...</div> : users.length ? (
            <div className="scroll">
              <table className="tbl">
                <thead><tr><th>Photo</th><th>Full name</th><th>Username</th><th>Role</th><th>Branch</th><th>Pharmacy drug licence no.</th><th>Pharmacist registration</th><th>Status</th><th>Actions</th></tr></thead>
                <tbody>
                  {users.map((user) => (
                    <tr key={user.id}>
                      <td><Avatar src={user.profilePhoto} name={user.fullName} size={36} /></td>
                      <td>{user.fullName}</td>
                      <td>{user.username}</td>
                      <td>{editingUserId === user.id ? (
                        <div className="form">
                          <select aria-label={`Role for ${user.fullName}`} value={roleDraft}
                            onChange={(event) => setRoleDraft(event.target.value)}>
                            <option value="ADMIN">Admin</option>
                            <option value="PHARMACIST">Pharmacist</option>
                          </select>
                          {roleDraft === 'PHARMACIST' && (
                            <input aria-label={`Pharmacist registration for ${user.fullName}`}
                              required maxLength={100} value={regNoDraft}
                              onChange={(event) => setRegNoDraft(event.target.value)}
                              placeholder="Registration number" />
                          )}
                        </div>
                      ) : (user.roles || []).join(', ')}</td>
                      <td>{user.branchName || '—'}</td>
                      <td>{branches.find((branch) => branch.id === user.branchId)?.drugLicenceNo || '—'}</td>
                      <td>{user.pharmacistRegNo
                        || branches.find((branch) => branch.id === user.branchId)?.pharmacistRegNo
                        || '—'}</td>
                      <td><span className={`badge ${user.active ? 'ACTIVE' : 'REJECTED'}`}>{user.active ? 'Active' : 'Inactive'}</span></td>
                      <td>
                        {user.username?.toLowerCase() === currentUser?.username?.toLowerCase() ? (
                          <span className="import-help">Current account</span>
                        ) : editingUserId === user.id ? (
                          <div className="row">
                            <button className="btn sm" type="button" disabled={busyUserId === user.id}
                              onClick={() => saveUserRole(user)}>{busyUserId === user.id ? 'Saving...' : 'Save role'}</button>
                            <button className="btn ghost sm" type="button" disabled={busyUserId === user.id}
                              onClick={() => setEditingUserId('')}>Cancel</button>
                          </div>
                        ) : (
                          <div className="row">
                            <button className="btn ghost sm" type="button" disabled={Boolean(busyUserId)}
                              onClick={() => beginRoleEdit(user)}>Change role</button>
                            <button className="btn ghost sm" type="button" disabled={Boolean(busyUserId)}
                              onClick={() => toggleUserActive(user)}>{user.active ? 'Deactivate' : 'Activate'}</button>
                          </div>
                        )}
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          ) : <Empty>No user accounts found.</Empty>}
          </section>
        </div>
      )}
    </>
  );
}

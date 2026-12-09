import { useEffect, useState } from 'react';
import { NavLink, Outlet } from 'react-router-dom';
import api, { errMsg } from '../api';
import { useAuth } from '../auth';

export default function Layout() {
  const { user, logout, hasRole } = useAuth();
  const [branches, setBranches] = useState([]);
  const [branchError, setBranchError] = useState('');
  const [selectedBranchId, setSelectedBranchId] = useState(localStorage.getItem('selectedBranchId') || '');
  const isAdmin = user?.roles?.includes('ADMIN');

  useEffect(() => {
    if (!isAdmin) return;
    api.get('/branches').then(({ data }) => {
      setBranches(data);
      setBranchError('');
      const saved = localStorage.getItem('selectedBranchId');
      const validSaved = data.some((branch) => branch.id === saved);
      const next = validSaved ? saved : user.branchId || data[0]?.id || '';
      setSelectedBranchId(next);
      if (next) localStorage.setItem('selectedBranchId', next);
    }).catch((e) => setBranchError(errMsg(e)));
  }, [isAdmin, user?.branchId]);

  const selectBranch = (branchId) => {
    setSelectedBranchId(branchId);
    localStorage.setItem('selectedBranchId', branchId);
    window.location.reload();
  };

  const link = (to, label, show = true) =>
    show && (
      <NavLink to={to} end={to === '/'} className={({ isActive }) => (isActive ? 'active' : '')}>
        {label}
      </NavLink>
    );
  return (
    <div className="shell">
      <nav className="side no-print">
        <div className="brand">
          PharmaOne 360
          <small>Dispensing and stock</small>
        </div>
        {link('/', 'Dashboard')}
        {link('/pos', 'New bill', hasRole('ADMIN', 'MANAGER', 'PHARMACIST', 'CASHIER'))}
        {link('/sales', 'Invoices')}
        {link('/medicines', 'Medicines')}
        {link('/inventory', 'Stock and expiry')}
        {link('/purchases', 'Purchases', hasRole('ADMIN', 'MANAGER', 'STOREKEEPER', 'AUDITOR'))}
        {link('/suppliers', 'Suppliers', hasRole('ADMIN', 'MANAGER', 'STOREKEEPER', 'AUDITOR'))}
        {link('/medicine-orders', 'Medicine orders', hasRole('ADMIN', 'MANAGER', 'STOREKEEPER', 'AUDITOR'))}
        {link('/registers', 'Registers', hasRole('ADMIN', 'MANAGER', 'PHARMACIST', 'AUDITOR'))}
        {link('/assistant', 'Local AI assistant')}
        {link('/discount-settings', 'Discount limits', hasRole('ADMIN'))}
        {link('/users', 'User accounts', hasRole('ADMIN'))}
        <div className="who">
          {user.fullName}
          <br />
          {user.roles.join(', ')}
          {isAdmin && branches.length > 0 ? (
            <label className="branch-switcher">
              Active branch
              <select value={selectedBranchId} onChange={(event) => selectBranch(event.target.value)}>
                {branches.map((branch) => <option key={branch.id} value={branch.id}>{branch.branchName}</option>)}
              </select>
            </label>
          ) : user.branchName ? (
            <>
              <br />
              {user.branchName}
            </>
          ) : null}
          {branchError && <small className="branch-error">{branchError}</small>}
          <br />
          <button className="btn ghost sm" onClick={logout}>Sign out</button>
        </div>
      </nav>
      <main className="main">
        <Outlet />
      </main>
    </div>
  );
}

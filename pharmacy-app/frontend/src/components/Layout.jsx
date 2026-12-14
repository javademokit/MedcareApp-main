import { useEffect, useState } from 'react';
import { Outlet, useLocation } from 'react-router-dom';
import api, { errMsg } from '../api';
import { useAuth } from '../auth';
import PharmacySidebar, { AppHeader } from './PharmacySidebar';

const PAGE_TITLES = {
  '/': 'Dashboard',
  '/pos': 'New invoice',
  '/sales': 'Invoices',
  '/discount-settings': 'Discount limits',
  '/suppliers': 'Suppliers',
  '/supplier-orders': 'Purchase orders',
  '/purchases': 'Purchase invoices',
  '/medicine-orders': 'Medicine requests',
  '/medicines': 'Medicines',
  '/inventory': 'Stock and expiry',
  '/registers': 'Registers',
  '/audit-invoices': 'Invoice audit',
  '/users': 'User accounts',
  '/users/create': 'Create account',
};

export default function Layout() {
  const { user, logout, hasRole } = useAuth();
  const { pathname } = useLocation();
  const [branches, setBranches] = useState([]);
  const [currentBranch, setCurrentBranch] = useState(null);
  const [branchError, setBranchError] = useState('');
  const [selectedBranchId, setSelectedBranchId] = useState(localStorage.getItem('selectedBranchId') || '');
  const isAdmin = user?.roles?.includes('ADMIN');

  useEffect(() => {
    if (!isAdmin) {
      let active = true;
      api.get('/branches/current').then(({ data }) => {
        if (active) {
          setCurrentBranch(data);
          setBranchError('');
        }
      }).catch((error) => { if (active) setBranchError(errMsg(error)); });
      return () => { active = false; };
    }
    setCurrentBranch(null);
    api.get('/branches').then(({ data }) => {
      setBranches(data);
      setBranchError('');
      const saved = localStorage.getItem('selectedBranchId');
      const validSaved = data.some((branch) => branch.id === saved);
      const validUserBranch = data.some((branch) => branch.id === user.branchId);
      const next = validSaved ? saved : validUserBranch ? user.branchId : data[0]?.id || '';
      setSelectedBranchId(next);
      if (next) localStorage.setItem('selectedBranchId', next);
      else localStorage.removeItem('selectedBranchId');
      if (next && saved !== next) window.location.reload();
    }).catch((error) => setBranchError(errMsg(error)));
  }, [isAdmin, user?.branchId]);

  const selectBranch = (branchId) => {
    setSelectedBranchId(branchId);
    localStorage.setItem('selectedBranchId', branchId);
    window.location.reload();
  };

  const activeBranch = isAdmin
    ? branches.find((branch) => branch.id === selectedBranchId)
    : currentBranch;
  const branchName = activeBranch?.branchName || user?.branchName;
  const configuredPharmacyName = activeBranch?.pharmacyName?.trim();
  const licenceNumber = activeBranch?.drugLicenceNo?.trim();
  const branchNamePharmacy = branchName?.includes('-')
    ? branchName.slice(branchName.indexOf('-') + 1).trim()
    : '';
  const displayedPharmacyName = configuredPharmacyName
    && configuredPharmacyName.toLowerCase() !== licenceNumber?.toLowerCase()
    ? configuredPharmacyName
    : branchNamePharmacy || 'Pharmacy';
  const pageTitle = PAGE_TITLES[pathname] || 'Pharmacy';

  return (
    <div className="pharmacy-app-shell">
      <PharmacySidebar
        branches={branches}
        selectedBranchId={selectedBranchId}
        onSelectBranch={selectBranch}
        branchError={branchError}
        user={user}
        onLogout={logout}
        hasRole={hasRole}
        pharmacyName={displayedPharmacyName}
      />
      <main className="main pharmacy-main">
        <AppHeader
          pageTitle={pageTitle}
          branchName={branchName}
          user={user}
        />
        <Outlet />
      </main>
    </div>
  );
}

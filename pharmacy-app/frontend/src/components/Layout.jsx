import { useEffect, useState } from 'react';
import { NavLink, Outlet, useLocation } from 'react-router-dom';
import api, { errMsg } from '../api';
import { useAuth } from '../auth';

const menuIcons = {
  dashboard: ['M3 3h8v8H3z', 'M14 3h7v5h-7z', 'M14 11h7v10h-7z', 'M3 14h8v7H3z'],
  invoice: ['M6 3h8l4 4v14H6z', 'M14 3v5h5', 'M9 12h6', 'M9 16h6'],
  invoices: ['M5 5h14v16H5z', 'M8 3h8v4H8z', 'M8 11h8', 'M8 15h8'],
  audit: ['M7 3h10v18H5V5h2', 'M9 9l2 2 4-4', 'M9 15h6'],
  medicines: ['M8 4a4 4 0 0 1 5.7 0l6.3 6.3a4 4 0 0 1-5.7 5.7L8 9.7A4 4 0 0 1 8 4Z', 'm10 11 5-5', 'M4 19h5', 'M6.5 16.5v5'],
  inventory: ['M3 7.5 12 3l9 4.5-9 4.5-9-4.5Z', 'M3 7.5v9L12 21l9-4.5v-9', 'M12 12v9', 'M7.5 5.25l9 4.5'],
  purchases: ['M3 4h2l2.2 11.2a2 2 0 0 0 2 1.6h8.5a2 2 0 0 0 2-1.6L21 8H6', 'M10 21h.01', 'M18 21h.01', 'M8 11h9'],
  suppliers: ['M3 7h11v10H3z', 'M14 10h4l3 3v4h-7z', 'M7 20a2 2 0 1 0 0-4 2 2 0 0 0 0 4Z', 'M18 20a2 2 0 1 0 0-4 2 2 0 0 0 0 4Z'],
  supplierOrders: ['M6 3h12v18H6z', 'M9 8h6', 'M9 12h6', 'M9 16h3', 'M3 7v12'],
  medicineOrders: ['M6 3h12v18H6z', 'M9 8h6', 'M12 11v6', 'M9 14h6'],
  registers: ['M4 4.5A2.5 2.5 0 0 1 6.5 2H20v18H6.5A2.5 2.5 0 0 1 4 17.5z', 'M4 17.5A2.5 2.5 0 0 1 6.5 15H20', 'M8 6h8', 'M8 10h8'],
  discounts: ['M19 5 5 19', 'M7 8a2 2 0 1 0 0-4 2 2 0 0 0 0 4Z', 'M17 20a2 2 0 1 0 0-4 2 2 0 0 0 0 4Z'],
  users: ['M16 21v-2a4 4 0 0 0-4-4H8a4 4 0 0 0-4 4v2', 'M10 11a4 4 0 1 0 0-8 4 4 0 0 0 0 8Z', 'M20 21v-2a4 4 0 0 0-3-3.87', 'M17 3.13a4 4 0 0 1 0 7.75'],
};

function MenuIcon({ name }) {
  return (
    <svg viewBox="0 0 24 24" focusable="false" aria-hidden="true">
      {menuIcons[name].map((path, index) => <path key={`${name}-${index}`} d={path} />)}
    </svg>
  );
}

export default function Layout() {
  const { user, logout, hasRole } = useAuth();
  const location = useLocation();
  const [branches, setBranches] = useState([]);
  const [branchError, setBranchError] = useState('');
  const [selectedBranchId, setSelectedBranchId] = useState(localStorage.getItem('selectedBranchId') || '');
  const isPurchaseRoute = location.pathname.startsWith('/purchases');
  const isSalesRoute = location.pathname.startsWith('/pos') || location.pathname.startsWith('/sales');
  const isSupplierRoute = location.pathname.startsWith('/suppliers')
    || location.pathname.startsWith('/supplier-orders')
    || location.pathname.startsWith('/medicine-orders');
  const [purchaseOpen, setPurchaseOpen] = useState(isPurchaseRoute);
  const [salesOpen, setSalesOpen] = useState(isSalesRoute);
  const [supplierOpen, setSupplierOpen] = useState(isSupplierRoute);
  const isAdmin = user?.roles?.includes('ADMIN');

  useEffect(() => {
    if (isPurchaseRoute) setPurchaseOpen(true);
  }, [isPurchaseRoute]);

  useEffect(() => {
    if (isSalesRoute) setSalesOpen(true);
  }, [isSalesRoute]);

  useEffect(() => {
    if (isSupplierRoute) setSupplierOpen(true);
  }, [isSupplierRoute]);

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

  const link = (to, label, icon, show = true) =>
    show && (
      <NavLink to={to} end={to === '/'} className={({ isActive }) => (isActive ? 'active' : '')}>
        <span className="nav-icon"><MenuIcon name={icon} /></span>
        <span className="nav-label">{label}</span>
      </NavLink>
    );
  return (
    <div className="shell">
      <nav className="side no-print">
        <div className="brand">
          PharmaOne 360
          <small>Dispensing and stock</small>
        </div>
        {link('/', 'Dashboard', 'dashboard')}
        {link('/audit-invoices', 'Audit invoices', 'audit', hasRole('ADMIN'))}
        {link('/medicines', 'Medicines', 'medicines')}
        {link('/inventory', 'Stock and expiry', 'inventory')}
        {hasRole('ADMIN', 'MANAGER', 'STOREKEEPER', 'AUDITOR') && (
          <div className="nav-section">
            <button
              type="button"
              className={`nav-section-toggle${isPurchaseRoute ? ' active' : ''}`}
              aria-expanded={purchaseOpen}
              aria-controls="purchase-management-items"
              onClick={() => setPurchaseOpen((open) => !open)}
            >
              <span>Purchase Management</span>
              <svg className="nav-chevron" viewBox="0 0 16 16" focusable="false" aria-hidden="true">
                <path d="m4 6 4 4 4-4" />
              </svg>
            </button>
            <div className="nav-section-items" id="purchase-management-items" hidden={!purchaseOpen}>
              {link('/purchases', 'Purchases', 'purchases', hasRole('ADMIN', 'MANAGER', 'STOREKEEPER', 'AUDITOR'))}
            </div>
          </div>
        )}
        <div className="nav-section">
          <button
            type="button"
            className={`nav-section-toggle${isSalesRoute ? ' active' : ''}`}
            aria-expanded={salesOpen}
            aria-controls="sales-billing-items"
            onClick={() => setSalesOpen((open) => !open)}
          >
            <span>Sales &amp; Billing</span>
            <svg className="nav-chevron" viewBox="0 0 16 16" focusable="false" aria-hidden="true">
              <path d="m4 6 4 4 4-4" />
            </svg>
          </button>
          <div className="nav-section-items" id="sales-billing-items" hidden={!salesOpen}>
            {link('/pos', 'Generate Invoice', 'invoice', hasRole('ADMIN', 'MANAGER', 'PHARMACIST', 'CASHIER'))}
            {link('/sales', 'Invoices', 'invoices')}
          </div>
        </div>
        {hasRole('ADMIN', 'MANAGER', 'STOREKEEPER', 'AUDITOR') && (
          <div className="nav-section">
            <button
              type="button"
              className={`nav-section-toggle${isSupplierRoute ? ' active' : ''}`}
              aria-expanded={supplierOpen}
              aria-controls="supplier-management-items"
              onClick={() => setSupplierOpen((open) => !open)}
            >
              <span>Supplier Management</span>
              <svg className="nav-chevron" viewBox="0 0 16 16" focusable="false" aria-hidden="true">
                <path d="m4 6 4 4 4-4" />
              </svg>
            </button>
            <div className="nav-section-items" id="supplier-management-items" hidden={!supplierOpen}>
              {link('/suppliers', 'Suppliers', 'suppliers', hasRole('ADMIN', 'MANAGER', 'STOREKEEPER', 'AUDITOR'))}
              {link('/supplier-orders', 'Supplier order list', 'supplierOrders', hasRole('ADMIN', 'MANAGER', 'STOREKEEPER', 'AUDITOR'))}
              {link('/medicine-orders', 'Medicine orders', 'medicineOrders', hasRole('ADMIN', 'MANAGER', 'STOREKEEPER', 'AUDITOR'))}
            </div>
          </div>
        )}
        {link('/registers', 'Registers', 'registers', hasRole('ADMIN', 'MANAGER', 'PHARMACIST', 'AUDITOR'))}
        {link('/discount-settings', 'Discount limits', 'discounts', hasRole('ADMIN'))}
        {link('/users', 'User accounts', 'users', hasRole('ADMIN'))}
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

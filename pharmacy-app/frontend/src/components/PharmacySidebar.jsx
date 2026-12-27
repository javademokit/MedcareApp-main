import Avatar from './Avatar';
import { useEffect, useState } from 'react';
import ExpiryBell from './ExpiryBell';
import SmsBell from './SmsBell';
import AuditBell from './AuditBell';
import { NavLink, useLocation } from 'react-router-dom';
import {
  BookOpenCheck,
  Boxes,
  ChevronDown,
  ClipboardCheck,
  ClipboardList,
  FilePenLine,
  FilePlus2,
  LayoutDashboard,
  LogOut,
  MapPin,
  PackagePlus,
  PanelLeftClose,
  PanelLeftOpen,
  Percent,
  Pill,
  ReceiptText,
  ShoppingCart,
  Truck,
  UsersRound,
} from 'lucide-react';
import './PharmacySidebar.css';

const MENU = [
  { id: 'dashboard', label: 'Dashboard', icon: LayoutDashboard, path: '/' },
  {
    id: 'sales',
    label: 'Sales & Billing',
    icon: ReceiptText,
    children: [
      { id: 'new-invoice', label: 'Generate Medical Bills', icon: FilePlus2, path: '/pos', roles: ['ADMIN', 'MANAGER', 'PHARMACIST', 'CASHIER'] },
      { id: 'non-register-bill', label: 'Generate Non-Registered Bill', icon: FilePenLine, path: '/non-register-bill', roles: ['ADMIN', 'MANAGER', 'PHARMACIST', 'CASHIER'] },
      { id: 'invoices', label: 'Customer Invoices', icon: ReceiptText, path: '/sales' },
      { id: 'supplier-catalog', label: 'Historical Medical Bills', icon: ClipboardList, path: '/supplier-catalog', roles: ['ADMIN', 'MANAGER', 'STOREKEEPER', 'AUDITOR'] },
    ],
  },
  {
    id: 'purchasing',
    label: 'Supplier Management',
    icon: ShoppingCart,
    children: [
      { id: 'suppliers', label: 'Supplier Registration', icon: Truck, path: '/suppliers', roles: ['ADMIN', 'MANAGER', 'STOREKEEPER', 'AUDITOR'] },
      { id: 'medicine-requests', label: 'Supplier Order', icon: PackagePlus, path: '/medicine-orders', roles: ['ADMIN', 'MANAGER', 'STOREKEEPER', 'AUDITOR'] },
      { id: 'purchase-invoices', label: 'Supplier Invoice Catalog and Manually Import', icon: ShoppingCart, path: '/purchases', roles: ['ADMIN', 'MANAGER', 'STOREKEEPER', 'AUDITOR'] },
      { id: 'bill-table', label: 'Import Supplier Invoices AI', icon: ClipboardList, path: '/bill-table', roles: ['ADMIN', 'MANAGER', 'STOREKEEPER'] },
      { id: 'purchase-orders', label: 'View Supplier Medicines', icon: ClipboardList, path: '/supplier-orders', roles: ['ADMIN', 'MANAGER', 'STOREKEEPER', 'AUDITOR'] },
      { id: 'supplier-dashboard', label: 'Supplier Dashboard', icon: LayoutDashboard, path: '/supplier-dashboard', roles: ['ADMIN', 'MANAGER', 'STOREKEEPER', 'AUDITOR'] },
      // Re-enable later: { id: 'invoice-scan', label: 'Scan purchase bill', icon: PackagePlus, path: '/invoice-scan', roles: ['ADMIN', 'MANAGER', 'STOREKEEPER'] },
    ],
  },
  {
    id: 'inventory',
    label: 'Inventory Management',
    icon: Boxes,
    children: [
      { id: 'medicines', label: 'Medicine Catalogue', icon: Pill, path: '/medicines' },
      { id: 'stock', label: 'Stock & expiry', icon: Boxes, path: '/inventory' },
    ],
  },
  {
    id: 'compliance',
    label: 'GST & compliance',
    icon: BookOpenCheck,
    children: [
      { id: 'registers', label: 'Drug registers', icon: BookOpenCheck, path: '/registers', roles: ['ADMIN', 'MANAGER', 'PHARMACIST', 'AUDITOR'] },
      { id: 'tax-audit', label: 'GST & tax', icon: ClipboardList, path: '/tax-audit', roles: ['ADMIN', 'MANAGER', 'AUDITOR'] },
    ],
  },
  {
    id: 'audit-module',
    label: 'Audit & reporting',
    disabled: true, // shown but not clickable for now
    icon: ClipboardCheck,
    children: [
      { id: 'audit-runs', label: 'Sales & Purchase Audit', icon: ClipboardCheck, path: '/audit', roles: ['ADMIN', 'MANAGER', 'AUDITOR'] },
      { id: 'purchase-returns', label: 'Purchase Returns', icon: Truck, path: '/purchase-returns', roles: ['ADMIN', 'MANAGER', 'STOREKEEPER', 'AUDITOR'] },
      { id: 'sales-returns', label: 'Sales Returns', icon: ReceiptText, path: '/sales-returns', roles: ['ADMIN', 'MANAGER', 'PHARMACIST', 'CASHIER', 'AUDITOR'] },
      { id: 'physical-count', label: 'Physical Stock Count', icon: Boxes, path: '/physical-count', roles: ['ADMIN', 'MANAGER', 'STOREKEEPER', 'AUDITOR'] },
    ],
  },
  {
    id: 'admin',
    label: 'Administration',
    icon: UsersRound,
    children: [
      { id: 'reward-points', label: 'Loyalty points', icon: Percent, path: '/reward-points', roles: ['ADMIN', 'MANAGER', 'PHARMACIST', 'STOREKEEPER'] },
      { id: 'discounts', label: 'Settings', icon: Percent, path: '/discount-settings', roles: ['ADMIN'] },
      { id: 'users', label: 'Users & roles', icon: UsersRound, path: '/users', roles: ['ADMIN'] },
    ],
  },
];

function routeIsActive(path, pathname) {
  if (path === '/bill-table' && pathname === '/saved-bills') return true; // the second tab of the same page
  return path === '/' ? pathname === '/' : pathname === path || pathname.startsWith(`${path}/`);
}

function roleLabel(roles = []) {
  const labels = {
    ADMIN: 'Owner',
    MANAGER: 'Manager',
    PHARMACIST: 'Pharmacist',
    CASHIER: 'Cashier',
    STOREKEEPER: 'Storekeeper',
    AUDITOR: 'Auditor',
  };
  return roles.map((role) => labels[role] || role).join(', ') || 'Staff';
}

export default function PharmacySidebar({
  branches,
  selectedBranchId,
  onSelectBranch,
  branchError,
  user,
  onLogout,
  hasRole,
}) {
  const { pathname } = useLocation();
  const [open, setOpen] = useState({ sales: true });
  const [collapsed, setCollapsed] = useState(false);
  const query = '';
  const normalizedQuery = query.trim().toLowerCase();
  const userName = user?.fullName?.trim() || user?.username || 'Store admin';
  const userRoles = user?.roles || [];
  const isAdmin = userRoles.includes('ADMIN');

  useEffect(() => {
    const activeGroup = MENU.find((item) => item.children?.some((child) => routeIsActive(child.path, pathname)));
    if (activeGroup) setOpen({ [activeGroup.id]: true });
  }, [pathname]);

  const items = MENU.map((item) => {
    if (!item.children) {
      return !normalizedQuery || item.label.toLowerCase().includes(normalizedQuery) ? item : null;
    }

    const visibleChildren = item.children.filter((child) => !child.roles || hasRole(...child.roles));
    if (visibleChildren.length === 0) return null;
    if (!normalizedQuery) return { ...item, children: visibleChildren };

    const matchingChildren = visibleChildren.filter((child) => child.label.toLowerCase().includes(normalizedQuery));
    if (item.label.toLowerCase().includes(normalizedQuery)) {
      return { ...item, children: visibleChildren, forceOpen: true };
    }
    return matchingChildren.length ? { ...item, children: matchingChildren, forceOpen: true } : null;
  }).filter(Boolean);

  const toggleGroup = (id) => {
    if (collapsed) setCollapsed(false);
    setOpen((groups) => ({ ...groups, [id]: !groups[id] }));
  };

  return (
    <aside className={`ps${collapsed ? ' is-collapsed' : ''}`} aria-label="Main menu">
      <div className="ps-head">
        <div className="ps-logo" aria-hidden="true">
          <img src="/zavetra-mark.png" alt="" />
        </div>
        <div className="ps-brand">
          <strong>Zavetra</strong>
          <span>Pharmacy software</span>
        </div>
        <button
          className="ps-toggle"
          type="button"
          onClick={() => setCollapsed((value) => !value)}
          aria-label={collapsed ? 'Expand menu' : 'Collapse menu'}
          aria-expanded={!collapsed}
        >
          {collapsed ? <PanelLeftOpen size={18} /> : <PanelLeftClose size={18} />}
        </button>
      </div>

      <nav className="ps-nav" aria-label="Pharmacy pages">
        {items.map((item) => {
          const Icon = item.icon;
          if (!item.children) {
            return (
              <NavLink
                key={item.id}
                to={item.path}
                end
                className={({ isActive }) => `ps-row${isActive ? ' is-active' : ''}`}
                aria-current={routeIsActive(item.path, pathname) ? 'page' : undefined}
                title={collapsed ? item.label : undefined}
              >
                <span className="ps-tile"><Icon size={19} /></span>
                <span className="ps-label">{item.label}</span>
              </NavLink>
            );
          }

          const hasActive = item.children.some((child) => routeIsActive(child.path, pathname));
          const isOpen = !item.disabled && (item.forceOpen || Boolean(open[item.id]));
          return (
            <div
              key={item.id}
              className={`ps-group${isOpen ? ' is-open' : ''}${hasActive ? ' has-active' : ''}`}
            >
              <button
                className="ps-row"
                type="button"
                onClick={() => !item.disabled && toggleGroup(item.id)}
                disabled={item.disabled}
                aria-disabled={item.disabled || undefined}
                style={item.disabled ? { opacity: 0.45, cursor: 'not-allowed' } : undefined}
                aria-expanded={isOpen}
                aria-controls={`pharmacy-menu-${item.id}`}
                title={collapsed ? item.label : undefined}
              >
                <span className="ps-tile"><Icon size={19} /></span>
                <span className="ps-label">{item.label}</span>
                {!item.disabled && <ChevronDown size={18} className="ps-chev" aria-hidden="true" />}
              </button>
              <div className="ps-children" id={`pharmacy-menu-${item.id}`}>
                <div className="ps-children-inner">
                  <ul>
                    {item.children.map((child) => {
                      const ChildIcon = child.icon;
                      const active = routeIsActive(child.path, pathname);
                      return (
                        <li key={child.id}>
                          <NavLink
                            to={child.path}
                            className={`ps-child${active ? ' is-active' : ''}`}
                            aria-current={active ? 'page' : undefined}
                            tabIndex={isOpen ? 0 : -1}
                            onClick={() => setOpen((groups) => ({ ...groups, [item.id]: true }))}
                          >
                            <ChildIcon size={16} aria-hidden="true" />
                            <span>{child.label}</span>
                          </NavLink>
                        </li>
                      );
                    })}
                  </ul>
                </div>
              </div>
            </div>
          );
        })}
        {normalizedQuery && items.length === 0 && (
          <p className="ps-no-results">No page matches “{query}”.</p>
        )}
      </nav>

      {isAdmin && branches.length > 1 && (
        <label className="ps-branch-switcher">
          <span>Active branch</span>
          <select value={selectedBranchId} onChange={(event) => onSelectBranch(event.target.value)}>
            {branches.map((branch) => (
              <option key={branch.id} value={branch.id}>{branch.branchName}</option>
            ))}
          </select>
        </label>
      )}
      {branchError && <p className="ps-branch-error" role="alert">{branchError}</p>}

      <div className="ps-foot">
        <div className="ps-avatar" aria-hidden="true" style={{ overflow: 'hidden' }}><Avatar src={user?.profilePhoto} name={userName} size={32} /></div>
        <div className="ps-user">
          <strong>{userName}</strong>
          <span>{roleLabel(userRoles)}</span>
        </div>
        <button className="ps-logout" type="button" onClick={onLogout} aria-label="Sign out" title="Sign out">
          <LogOut size={17} />
        </button>
      </div>
    </aside>
  );
}

export function AppHeader({ pageTitle, branchName, user }) {
  const userName = user?.fullName?.trim() || user?.username || 'Store admin';
  const userRole = roleLabel(user?.roles || []);

  return (
    <header className="ph">
      <span className="ph-title" aria-hidden="true">{pageTitle}</span>
      {branchName && (
        <div className="ph-branch" title={`Logged in branch: ${branchName}`}>
          <span className="ph-branch-icon" aria-hidden="true"><MapPin size={14} /></span>
          <div className="ph-branch-copy">
            <small>Logged in branch</small>
            <strong>{branchName}</strong>
          </div>
        </div>
      )}
      <SmsBell />
      <AuditBell />
      <ExpiryBell />
      <div className="ph-user">
        <span className="ph-avatar" aria-hidden="true" style={{ overflow: 'hidden' }}><Avatar src={user?.profilePhoto} name={userName} size={32} /></span>
        <div className="ph-user-copy">
          <strong>{userName}</strong>
          <span>{userRole}</span>
        </div>
      </div>
    </header>
  );
}

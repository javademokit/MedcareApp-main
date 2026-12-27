import { Navigate, Route, Routes } from 'react-router-dom';
import { useAuth } from './auth';
import Layout from './components/Layout';
import Login from './pages/Login';
import Dashboard from './pages/Dashboard';
import Pos from './pages/Pos';
import NonRegisterBill from './pages/NonRegisterBill';
import Medicines from './pages/Medicines';
import Inventory from './pages/Inventory';
import Purchases from './pages/Purchases';
import MedicineOrders from './pages/MedicineOrders';
import Suppliers from './pages/Suppliers';
import SupplierOrders from './pages/SupplierOrders';
import Sales from './pages/Sales';
import AuditRuns from './pages/AuditRuns';
import AuditRunDetail from './pages/AuditRunDetail';
import PurchaseReturns from './pages/PurchaseReturns';
import SalesReturns from './pages/SalesReturns';
import PhysicalCount from './pages/PhysicalCount';
import SupplierDashboard from './pages/SupplierDashboard';
import SupplierCatalog from './pages/SupplierCatalog';
import Registers from './pages/Registers';
import UserManagement from './pages/UserManagement';
import CreateUser from './pages/CreateUser';
import DiscountSettings from './pages/DiscountSettings';
import RewardPoints from './pages/RewardPoints';
import TaxAudit from './pages/TaxAudit';
import InvoiceScan from './pages/InvoiceScan';
import BillTable from './pages/BillTable';
import SavedBills from './pages/SavedBills';
import SiteHeader from './components/SiteHeader';
import SiteFooter from './components/SiteFooter';
import './components/SiteChrome.css';

function Protected({ children }) {
  const { user } = useAuth();
  return user ? children : <Navigate to="/login" replace />;
}

function AdminOnly({ children }) {
  const { hasRole } = useAuth();
  return hasRole('ADMIN') ? children : <Navigate to="/" replace />;
}

// Same roles that the bill reading API accepts.
function StockRoles({ children }) {
  const { hasRole } = useAuth();
  return hasRole('ADMIN', 'MANAGER', 'STOREKEEPER') ? children : <Navigate to="/" replace />;
}

// Same roles that can open "Generate Medical Bills" in the menu.
function BillingRoles({ children }) {
  const { hasRole } = useAuth();
  return hasRole('ADMIN', 'MANAGER', 'PHARMACIST', 'CASHIER') ? children : <Navigate to="/" replace />;
}

function LoginPage() {
  return (
    <div className="site-frame">
      <SiteHeader />
      <main className="site-route-content"><Login /></main>
      <SiteFooter />
    </div>
  );
}

export default function App() {
  return (
    <Routes>
      <Route path="/login" element={<LoginPage />} />
      <Route element={<Protected><Layout /></Protected>}>
        <Route index element={<Dashboard />} />
        <Route path="pos" element={<Pos />} />
        <Route path="non-register-bill" element={<BillingRoles><NonRegisterBill /></BillingRoles>} />
        <Route path="sales" element={<Sales />} />
        <Route path="audit" element={<AuditRuns />} />
        <Route path="audit/:id" element={<AuditRunDetail />} />
        <Route path="purchase-returns" element={<PurchaseReturns />} />
        <Route path="sales-returns" element={<SalesReturns />} />
        <Route path="physical-count" element={<PhysicalCount />} />
        <Route path="supplier-dashboard" element={<SupplierDashboard />} />
        <Route path="supplier-catalog" element={<SupplierCatalog />} />
        <Route path="medicines" element={<Medicines />} />
        <Route path="inventory" element={<Inventory />} />
        <Route path="purchases" element={<Purchases />} />
        <Route path="suppliers" element={<Suppliers />} />
        <Route path="supplier-orders" element={<SupplierOrders />} />
        <Route path="medicine-orders" element={<MedicineOrders />} />
        <Route path="registers" element={<Registers />} />
        <Route path="reward-points" element={<RewardPoints />} />
        <Route path="tax-audit" element={<TaxAudit />} />
        <Route path="bill-table" element={<StockRoles><BillTable /></StockRoles>} />
        <Route path="saved-bills" element={<StockRoles><SavedBills /></StockRoles>} />
        <Route path="invoice-scan" element={<InvoiceScan />} />
        <Route path="discount-settings" element={<AdminOnly><DiscountSettings /></AdminOnly>} />
        <Route path="users" element={<AdminOnly><UserManagement /></AdminOnly>} />
        <Route path="users/create" element={<AdminOnly><CreateUser /></AdminOnly>} />
      </Route>
      <Route path="*" element={<Navigate to="/" replace />} />
    </Routes>
  );
}

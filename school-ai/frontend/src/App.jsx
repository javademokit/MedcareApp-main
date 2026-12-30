import { NavLink, Route, Routes } from 'react-router-dom';
import { LayoutDashboard, Users, CalendarCheck, Wallet, GraduationCap, Sparkles, ClipboardList, ScrollText, School, UserPlus } from 'lucide-react';
import Dashboard from './pages/Dashboard.jsx';
import Students from './pages/Students.jsx';
import Attendance from './pages/Attendance.jsx';
import Fees from './pages/Fees.jsx';
import Exams from './pages/Exams.jsx';
import AiWorkflow from './pages/AiWorkflow.jsx';
import Registration from './pages/Registration.jsx';
import Results from './pages/Results.jsx';
import Marksheets from './pages/Marksheets.jsx';
import StudentResults from './pages/StudentResults.jsx';
import Admissions from './pages/Admissions.jsx';
import Application from './pages/Application.jsx';
import StudentFees from './pages/StudentFees.jsx';
import Receipt from './pages/Receipt.jsx';
import SchoolDetails from './pages/SchoolDetails.jsx';

const MENU = [
  { to: '/', label: 'Dashboard', icon: LayoutDashboard },
  { to: '/admissions', label: 'Admissions', icon: UserPlus },
  { to: '/students', label: 'Students', icon: Users },
  { to: '/registration', label: 'Registration', icon: ClipboardList },
  { to: '/attendance', label: 'Attendance', icon: CalendarCheck },
  { to: '/exams', label: 'Class tests', icon: GraduationCap },
  { to: '/results', label: 'Results and marksheets', icon: ScrollText },
  { to: '/fees', label: 'Fees', icon: Wallet },
  { to: '/ai', label: 'AI workflow', icon: Sparkles },
  { to: '/school', label: 'School details', icon: School },
];

export default function App() {
  return (
    <div className="shell">
      <aside className="side">
        <div className="brand"><span className="brand-mark">Z</span><div><strong>Zavetra</strong><small>School AI</small></div></div>
        <nav>
          {MENU.map(({ to, label, icon: Icon }) => (
            <NavLink key={to} to={to} end={to === '/'} className={({ isActive }) => `nav-link${isActive ? ' is-active' : ''}`}>
              <Icon size={18} aria-hidden="true" /> {label}
            </NavLink>
          ))}
        </nav>
        <p className="side-note">Zavetra Tech &amp; AI</p>
      </aside>
      <main className="main">
        <Routes>
          <Route path="/" element={<Dashboard />} />
          <Route path="/students" element={<Students />} />
          <Route path="/attendance" element={<Attendance />} />
          <Route path="/exams" element={<Exams />} />
          <Route path="/fees" element={<Fees />} />
          <Route path="/admissions" element={<Admissions />} />
          <Route path="/admissions/:id" element={<Application />} />
          <Route path="/fees/student/:id" element={<StudentFees />} />
          <Route path="/receipts/:id" element={<Receipt />} />
          <Route path="/registration" element={<Registration />} />
          <Route path="/results" element={<Results />} />
          <Route path="/marksheets" element={<Marksheets />} />
          <Route path="/students/:id/results" element={<StudentResults />} />
          <Route path="/school" element={<SchoolDetails />} />
          <Route path="/ai" element={<AiWorkflow />} />
        </Routes>
      </main>
    </div>
  );
}

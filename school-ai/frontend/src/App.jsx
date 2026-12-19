import { NavLink, Route, Routes } from 'react-router-dom';
import { LayoutDashboard, Users, CalendarCheck, Wallet, GraduationCap, Sparkles } from 'lucide-react';
import Dashboard from './pages/Dashboard.jsx';
import Students from './pages/Students.jsx';
import Attendance from './pages/Attendance.jsx';
import Fees from './pages/Fees.jsx';
import Exams from './pages/Exams.jsx';
import AiWorkflow from './pages/AiWorkflow.jsx';

const MENU = [
  { to: '/', label: 'Dashboard', icon: LayoutDashboard },
  { to: '/students', label: 'Students', icon: Users },
  { to: '/attendance', label: 'Attendance', icon: CalendarCheck },
  { to: '/exams', label: 'Exams and marks', icon: GraduationCap },
  { to: '/fees', label: 'Fees', icon: Wallet },
  { to: '/ai', label: 'AI workflow', icon: Sparkles },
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
          <Route path="/ai" element={<AiWorkflow />} />
        </Routes>
      </main>
    </div>
  );
}

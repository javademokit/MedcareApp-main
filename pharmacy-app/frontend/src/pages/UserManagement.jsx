import { useCallback, useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import api, { errMsg } from '../api';
import { useAuth } from '../auth';
import { Empty } from '../components/ui';

export default function UserManagement() {
  const { hasRole } = useAuth();
  const navigate = useNavigate();
  const [users, setUsers] = useState([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');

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

  useEffect(() => {
    loadUsers();
  }, [loadUsers]);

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
      {loading ? <div className="empty">Loading user accounts...</div> : users.length ? (
        <div className="scroll">
          <table className="tbl">
            <thead><tr><th>Full name</th><th>Username</th><th>Role</th><th>Pharmacist registration</th><th>Status</th></tr></thead>
            <tbody>
              {users.map((user) => (
                <tr key={user.id}>
                  <td>{user.fullName}</td>
                  <td>{user.username}</td>
                  <td>{(user.roles || []).join(', ')}</td>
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

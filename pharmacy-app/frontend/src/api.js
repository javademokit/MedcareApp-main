import axios from 'axios';

const baseURL = (import.meta.env.VITE_API_BASE_URL || '/api/v1').trim().replace(/\/+$/, '');
const api = axios.create({ baseURL });

api.interceptors.request.use((cfg) => {
  const t = localStorage.getItem('token');
  if (t) cfg.headers.Authorization = `Bearer ${t}`;
  if (t) {
    const user = JSON.parse(localStorage.getItem('user') || 'null');
    const branchId = user?.roles?.includes('ADMIN')
      ? localStorage.getItem('selectedBranchId') || user.branchId
      : null;
    if (branchId) cfg.headers['X-Branch-Id'] = branchId;
  }
  return cfg;
});

api.interceptors.response.use(
  (r) => r,
  (e) => {
    if (e.response?.data?.code === 'LICENSE_EXPIRED') window.dispatchEvent(new Event('license-expired'));
    if (e.response?.status === 401 && !location.pathname.startsWith('/login')) {
      localStorage.clear();
      location.href = '/login';
    }
    return Promise.reject(e);
  }
);

export const errMsg = (e) => e.response?.data?.error || e.message || 'Something went wrong';
export default api;

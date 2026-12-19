import axios from 'axios';

const api = axios.create({ baseURL: '/api' });

export function errorText(e, fallback = 'Something went wrong. Try again.') {
  if (e?.response?.data?.message) return e.response.data.message;
  if (!e?.response) return 'Cannot reach the School AI server. Start the backend and try again.';
  return fallback;
}

export default api;

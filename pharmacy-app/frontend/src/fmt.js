export const money = (n) =>
  new Intl.NumberFormat('en-IN', { style: 'currency', currency: 'INR', minimumFractionDigits: 2 }).format(Number(n ?? 0));
export const date = (d) => (d ? new Date(d).toLocaleDateString('en-IN', { day: '2-digit', month: 'short', year: 'numeric' }) : '');
export const dateTime = (d) => (d ? new Date(d).toLocaleString('en-IN', { dateStyle: 'medium', timeStyle: 'short' }) : '');
export const daysUntil = (d) => Math.ceil((new Date(d) - new Date().setHours(0, 0, 0, 0)) / 86400000);
export const stockRequestStatusLabel = (status) => ({
  OPEN: 'Requested',
  ORDERED: 'Order placed',
  FULFILLED: 'Received',
  REJECTED: 'Rejected',
}[status] || status || 'Unknown');
export const stockRequestPatientRange = (request) => {
  const group = { PEDIATRIC: 'Pediatric', ADULT: 'Adult', BOTH: 'Any age group' }[request.patientGroup] || 'Not specified';
  const min = request.minAgeYears;
  const max = request.maxAgeYears;
  if (min == null && max == null) return group;
  if (min != null && max != null) return `${group} · ${min}-${max} years`;
  return `${group} · ${min != null ? `from ${min}` : `up to ${max}`} years`;
};

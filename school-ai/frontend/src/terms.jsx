import { useCallback, useEffect, useState } from 'react';
import { useSearchParams } from 'react-router-dom';
import api, { errorText } from './api.js';
import useLive from './live.js';

export const semesterName = (s) => (Number(s) === 0 ? 'Full year' : `Semester ${s}`);
export const classLabel = (c) => `${c.className} ${c.section}`.trim();

export const RESULT_PILL = { PASS: 'ok', COMPARTMENT: 'warn', FAIL: 'bad', INCOMPLETE: 'plain' };
export const RESULT_TEXT = { PASS: 'Pass', COMPARTMENT: 'Compartment', FAIL: 'Fail', INCOMPLETE: 'Marks missing' };

/** Year, semester and class chosen on the page. They are kept in the address, so a page can be bookmarked. */
export function useTerm() {
  const [params, setParams] = useSearchParams();
  const [years, setYears] = useState(null);
  const [classes, setClasses] = useState(null);
  const [error, setError] = useState('');

  useEffect(() => { api.get('/academics/years').then((r) => setYears(r.data)).catch((e) => setError(errorText(e))); }, []);

  const year = params.get('year') || years?.current || '';
  const semester = Number(params.get('semester') ?? years?.currentSemester ?? 1);

  const loadClasses = useCallback(() => {
    if (year) api.get('/academics/overview', { params: { year } }).then((r) => { setClasses(r.data); setError(''); }).catch((e) => setError(errorText(e)));
  }, [year]);
  useEffect(loadClasses, [loadClasses]);
  useLive(loadClasses);

  const chosen = params.get('class');
  const current = classes?.find((c) => classLabel(c) === chosen) || (chosen ? null : classes?.[0]) || null;

  const set = (next) => {
    const p = new URLSearchParams(params);
    Object.entries(next).forEach(([k, v]) => p.set(k, v));
    setParams(p, { replace: true });
  };

  return { years: years?.years || [], currentYear: years?.current, year, semester, classes: classes || [], loaded: !!classes, current, set, error };
}

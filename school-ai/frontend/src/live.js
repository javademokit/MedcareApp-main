import { useEffect, useRef } from 'react';

// One connection per browser tab, shared by every screen.
let source;
const listeners = new Set();

function connect() {
  if (source) return;
  source = new EventSource('/api/academics/live');
  source.addEventListener('change', (e) => {
    const change = JSON.parse(e.data);
    listeners.forEach((fn) => fn(change));
  });
}

/** Calls fn whenever registrations, subjects, marks or results change on the server. */
export default function useLive(fn) {
  const latest = useRef(fn);
  latest.current = fn;
  useEffect(() => {
    connect();
    const call = (c) => latest.current(c);
    listeners.add(call);
    return () => {
      listeners.delete(call);
      if (!listeners.size) { source?.close(); source = undefined; }
    };
  }, []);
}

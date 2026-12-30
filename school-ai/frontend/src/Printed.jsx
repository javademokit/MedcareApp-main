import { useEffect, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import { attempt } from './money.jsx';
import downloadPdf from './pdf.js';

/** A printed page with its download and print buttons. */
export default function Printed({ back, backText, name, selector, children }) {
  const box = useRef(null);
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  const save = () => attempt({ setBusy, setError, setMsg: () => {} }, () => downloadPdf(box.current.querySelector(selector), name), () => 'The PDF could not be made. Use Print and choose “Save as PDF”.');
  useEffect(() => { const old = document.title; document.title = name; return () => { document.title = old; }; }, [name]);
  return (
    <div className="page sheets" ref={box}>
      <div className="row between no-print"><Link to={back}>{backText}</Link>
        <div className="row"><button className="btn ghost" onClick={() => window.print()}>Print</button><button className="btn" onClick={save} disabled={busy}>{busy ? 'Making PDF…' : 'Download PDF'}</button></div></div>
      {error && <p className="error no-print" role="alert">{error}</p>}
      <div className="scroll">{children}</div>
    </div>
  );
}

import { useEffect, useRef, useState } from 'react';
import api, { errMsg } from '../api';
import './BillTable.css';

/** Upload a supplier bill and see its items as a table. The pharmacy computer reads it: no AI, no internet. */
export default function BillTable() {
  const [file, setFile] = useState(null);
  const [view, setView] = useState('');
  const [bill, setBill] = useState(null);
  const [busy, setBusy] = useState(false);
  const [err, setErr] = useState('');
  const [drag, setDrag] = useState(false);
  const input = useRef();
  const turn = useRef(0);

  useEffect(() => () => { if (view) URL.revokeObjectURL(view); }, [view]);

  const read = async (picked) => {
    if (!picked || busy) return;
    if (!/\.(pdf|jpe?g|png)$/i.test(picked.name)) { setErr('Choose a PDF, JPG or PNG file.'); return; }
    const mine = ++turn.current;
    setFile(picked); setView(URL.createObjectURL(picked)); setBill(null); setErr(''); setBusy(true);
    try {
      const form = new FormData();
      form.append('file', picked);
      const { data } = await api.post('/bill-text/table', form, { timeout: 300000 });
      if (mine === turn.current) setBill(data);
    } catch (e) {
      if (mine === turn.current) setErr(errMsg(e));
    } finally {
      if (mine === turn.current) setBusy(false);
    }
  };

  const download = () => {
    const url = URL.createObjectURL(new Blob([bill.text], { type: 'text/plain;charset=utf-8' }));
    const a = document.createElement('a');
    a.href = url; a.download = bill.fileName; a.click();
    URL.revokeObjectURL(url);
  };

  const rows = bill ? bill.tables.flatMap((t) => t.rows) : [];
  const wrong = rows.filter((r) => r.check === 'WRONG').length;
  const unclear = rows.reduce((n, r) => n + r.cells.filter((c) => c.doubtful).length, 0);

  return (
    <>
      <div className="head">
        <div>
          <h1>Bill to table</h1>
          <p className="import-help">Upload a supplier bill. Its medicines are shown as a table, like on the bill. No AI is used, and your stock is not changed.</p>
        </div>
      </div>

      <section className="scan-card">
        <div className={'scan-drop bill-drop' + (drag ? ' on' : '')}
          onDragOver={(e) => { e.preventDefault(); setDrag(true); }} onDragLeave={() => setDrag(false)}
          onDrop={(e) => { e.preventDefault(); setDrag(false); read(e.dataTransfer.files[0]); }}>
          <b>{file ? file.name : 'Drop the bill here, or choose it'}</b>
          <button type="button" className="btn" disabled={busy} onClick={() => input.current.click()}>{file ? 'Choose another bill' : 'Choose PDF or photo'}</button>
          <small>PDF, JPG or PNG. A flat, sharp, well-lit photo reads best.</small>
          <input ref={input} type="file" accept=".pdf,.jpg,.jpeg,.png" hidden onChange={(e) => { read(e.target.files[0]); e.target.value = ''; }} />
        </div>
      </section>

      {busy && <div className="alert ok" role="status">Reading the bill. This can take up to 30 seconds.</div>}
      {err && <div className="alert err" role="alert">{err}</div>}

      {bill && (
        <section className="scan-card">
          <div className="scan-row-head">
            <h2>Medicines ({rows.length})</h2>
            <button type="button" className="btn ghost sm" onClick={download}>Download text file</button>
          </div>
          {bill.tables.length === 0 && <div className="alert warn">No medicine table was found on this bill. Try a straighter, sharper photo. The text that was read is below.</div>}
          {rows.length > 0 && !bill.exact && (
            <p className="bill-note">
              This is a scan or photo, so letters and numbers can be misread. Compare it with the bill before you use it.
              {unclear > 0 && <> <mark>Yellow</mark> = not read clearly.</>}
              {wrong > 0 && <> <span className="bill-check wrong">Check</span> = quantity × rate does not match the printed amount ({wrong} {wrong === 1 ? 'row' : 'rows'}).</>}
            </p>
          )}
          {bill.tables.map((t, n) => (
            <div className="bill-table-wrap" key={n} tabIndex={0} aria-label="Medicines on the bill">
              <table className="bill-table">
                <thead><tr><th>#</th>{t.headings.map((h, c) => <th key={c} className={t.figures[c] ? 'num' : ''}>{h}</th>)}<th>Sum</th></tr></thead>
                <tbody>
                  {t.rows.map((r, i) => (
                    <tr key={i} className={r.check === 'WRONG' ? 'wrong' : ''}>
                      <td className="no">{i + 1}</td>
                      {r.cells.map((c, k) => (
                        <td key={k} className={(t.figures[k] ? 'num' : '') + (c.doubtful ? ' unsure' : '')} title={c.doubtful ? 'Not read clearly. Check with the bill.' : undefined}>{c.text}</td>
                      ))}
                      <td>{r.check === 'OK' && <span className="bill-check ok">OK</span>}{r.check === 'WRONG' && <span className="bill-check wrong">Check</span>}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          ))}
        </section>
      )}

      {file && view && (
        <section className="scan-card">
          <h2>Your bill</h2>
          {/\.pdf$/i.test(file.name) ? <iframe className="bill-view" src={view} title="Uploaded bill" /> : <img className="bill-photo" src={view} alt="Uploaded bill" />}
        </section>
      )}

      {bill && (
        <details className="scan-card">
          <summary>All text read from the bill</summary>
          <pre className="bill-text">{bill.text}</pre>
        </details>
      )}
    </>
  );
}

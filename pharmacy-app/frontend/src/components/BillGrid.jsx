import { NavLink } from 'react-router-dom';
import '../pages/BillTable.css';

export function BillTabs() {
  return (
    <nav className="bill-tabs" aria-label="Supplier bills">
      <NavLink to="/bill-table">Upload bill</NavLink>
      <NavLink to="/saved-bills">Saved invoices</NavLink>
    </nav>
  );
}

const Sum = ({ row }) => {
  if (row.edited) return <span className="bill-check edited">Edited</span>;
  if (row.check === 'OK') return <span className="bill-check ok">OK</span>;
  return row.check === 'WRONG' ? <span className="bill-check wrong">Check</span> : null;
};

/** The medicines of one bill under the bill's own headings. With onEdit the values can be corrected; with onRemove a row can be taken out. */
export default function BillGrid({ table, onEdit, onRemove }) {
  return (
    <div className="bill-table-wrap" tabIndex={0} aria-label="Medicines on the bill">
      <table className="bill-table">
        <thead>
          <tr>
            <th>#</th>
            {table.headings.map((h, c) => <th key={c} className={table.figures[c] ? 'num' : ''}>{h}</th>)}
            <th>Sum</th>{onRemove && <th aria-label="Remove row" />}
          </tr>
        </thead>
        <tbody>
          {table.rows.map((r, i) => (
            <tr key={r.key ?? i} className={r.check === 'WRONG' && !r.edited ? 'wrong' : ''}>
              <td className="no">{i + 1}</td>
              {r.cells.map((c, k) => (
                <td key={k} className={(table.figures[k] ? 'num' : '') + (c.doubtful ? ' unsure' : '') + (onEdit ? ' edit' : '')}
                  title={c.doubtful ? 'Not read clearly. Check with the bill.' : undefined}>
                  {onEdit
                    ? <input aria-label={`${table.headings[k] || 'Value'}, row ${i + 1}`} value={c.text} maxLength={300}
                        style={{ width: `${Math.max(3, c.text.length + 2)}ch` }} onChange={(e) => onEdit(i, k, e.target.value)} />
                    : c.text}
                </td>
              ))}
              <td><Sum row={r} /></td>
              {onRemove && <td><button type="button" className="bill-x" aria-label={`Remove row ${i + 1}`} title="Remove this row" onClick={() => onRemove(i)}>×</button></td>}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

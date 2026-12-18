import { INVOICE_TERMS } from '../config';
import { dateTime, date, money } from '../fmt';
import { Modal } from './ui';

export default function Invoice({ sale, onClose }) {
  const words = (s) => s; // keep simple; add number-to-words if needed for your invoice format
  const discountLabel = (line) =>
    `${money(line.discountAmount ?? 0)} (${(Number(line.discountPercent) || 0).toFixed(2)}%)`;
  return (
    <Modal title={`Invoice ${sale.invoiceNo}`} onClose={onClose} wide>
      <div className="invoice invoice-print">
        <div className="invoice-header">
          <svg className="invoice-logo" viewBox="0 0 64 64" role="img" aria-label="Pharmacy logo">
            <rect x="3" y="3" width="58" height="58" rx="16" fill="#167a45" />
            <path d="M27 14h10v13h13v10H37v13H27V37H14V27h13z" fill="#fff" />
          </svg>
          <div>
            <h3>{sale.pharmacyName || 'Pharmacy profile not set'}</h3>
            {sale.pharmacyAddress && <div>{sale.pharmacyAddress}</div>}
            {sale.pharmacyGstin && <div>GST registration no.: {sale.pharmacyGstin}</div>}
            {sale.pharmacyDrugLicenceNo && <div>Drug licence no.: {sale.pharmacyDrugLicenceNo}</div>}
          </div>
        </div>
        <div className="meta">
          <div>
            <b>Tax invoice</b> {sale.invoiceNo}
            {sale.status === 'CANCELLED' && <b> (CANCELLED)</b>}
            <br />
            {dateTime(sale.invoiceDate)}
          </div>
          <div className="invoice-parties">
            <div>
              <b>Customer details</b>
              <br />Registration no.: {sale.patientRegNo || '—'}
              <br />Name: {sale.customerName || 'Walk-in'}
              <br />Mobile: {sale.customerPhone || '—'}
              <br />Address: {sale.customerAddress || '—'}
              <br />Patient type: {sale.patientType === 'PEDIATRIC' ? 'Pediatric' : sale.patientType === 'ADULT' ? 'Adult' : '—'}
              <br />Age: {sale.patientAge == null ? '—' : `${sale.patientAge} years`}
            </div>
            <div>
              <b>Doctor details</b>
              <br />Name: {sale.doctorName || '—'}
              <br />Registration no.: {sale.doctorRegNo || '—'}
            </div>
          </div>
        </div>
        <div className="scroll invoice-table-scroll">
          <table>
            <thead>
              <tr><th>Item</th><th>Batch</th><th>Exp</th><th>HSN</th><th className="r">MRP/pack</th><th className="r">Qty (units)</th><th className="r">Discount amount (%)</th><th className="r">GST%</th><th className="r">Total amount</th></tr>
            </thead>
            <tbody>
              {sale.items.map((l, i) => (
                <tr key={i}>
                  <td>{l.name}</td><td>{l.batchNo}</td><td>{date(l.expiryDate)}</td><td>{l.hsn}</td>
                  <td className="r">{Number(l.mrp).toFixed(2)}</td><td className="r">{l.qty}</td>
                  <td className="r">{discountLabel(l)}</td>
                  <td className="r">{Number(l.gstPercent)}</td>
                  <td className="r">{Number(l.total).toFixed(2)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
        <div className="r">
          Taxable {money(sale.taxable)}
          {sale.interState ? <> | IGST {money(sale.igst)}</> : <> | CGST {money(sale.cgst)} | SGST {money(sale.sgst)}</>}
          {' '}| Round off {money(sale.roundOff)}
          {Number(sale.pointsDiscount) > 0 && <><br />Reward points used: {sale.pointsRedeemed} (−{money(sale.pointsDiscount)})</>}
          {Number(sale.pointsEarned) > 0 && <><br />Points earned on this bill: +{sale.pointsEarned}</>}
          <br />
          <b style={{ fontSize: 16 }}>Total amount {money(sale.grandTotal)}</b> ({words(sale.paymentMode)})
        </div>
        <div className="sig">
          <div>
            Dispensed by: {sale.dispensedBy || sale.createdBy}
            {sale.createdBy && sale.dispensedBy && sale.createdBy !== sale.dispensedBy
              && <><br />Bill created by: {sale.createdBy}</>}
            {sale.pharmacistRegNo && <><br />Registered pharmacist Reg. No: {sale.pharmacistRegNo}</>}
          </div>
          <div>Authorised signatory</div>
        </div>
        <p className="invoice-gst-note">MRP is inclusive of GST.</p>
        <div className="invoice-terms">
          <strong>Terms and conditions</strong>
          <ol>{INVOICE_TERMS.map((term) => <li key={term}>{term}</li>)}</ol>
        </div>
      </div>
      <div className="row no-print" style={{ marginTop: 12 }}>
        <button className="btn" onClick={() => window.print()}>Print invoice</button>
      </div>
    </Modal>
  );
}

import { INVOICE_TERMS } from '../config';
import { date, money } from '../fmt';
import { Modal } from './ui';

const POWERED_BY = 'Zavetra';

const ONES = ['', 'One', 'Two', 'Three', 'Four', 'Five', 'Six', 'Seven', 'Eight', 'Nine', 'Ten', 'Eleven', 'Twelve', 'Thirteen', 'Fourteen',
  'Fifteen', 'Sixteen', 'Seventeen', 'Eighteen', 'Nineteen'];
const TENS = ['', '', 'Twenty', 'Thirty', 'Forty', 'Fifty', 'Sixty', 'Seventy', 'Eighty', 'Ninety'];

function below1000(n) {
  let s = '';
  if (n >= 100) { s += `${ONES[Math.floor(n / 100)]} Hundred`; n %= 100; if (n) s += ' '; }
  if (n >= 20) { s += TENS[Math.floor(n / 10)]; n %= 10; if (n) s += ` ${ONES[n]}`; } else if (n > 0) s += ONES[n];
  return s;
}

/** Amount in words, Indian style (thousand, lakh, crore). */
function rupeesInWords(amount) {
  const total = Math.round(Number(amount || 0) * 100);
  let rupees = Math.floor(total / 100);
  const paise = total % 100;
  if (rupees === 0 && paise === 0) return 'Zero rupees only';
  const parts = [];
  const crore = Math.floor(rupees / 10000000); rupees %= 10000000;
  const lakh = Math.floor(rupees / 100000); rupees %= 100000;
  const thousand = Math.floor(rupees / 1000); rupees %= 1000;
  if (crore) parts.push(`${below1000(crore)} Crore`);
  if (lakh) parts.push(`${below1000(lakh)} Lakh`);
  if (thousand) parts.push(`${below1000(thousand)} Thousand`);
  if (rupees) parts.push(below1000(rupees));
  const r = parts.join(' ');
  const text = r ? `${r} rupees` : '';
  const p = paise ? `${below1000(paise)} paise` : '';
  return `${[text, p].filter(Boolean).join(' and ')} only`.replace(/^./, (c) => c.toUpperCase());
}

const timeOf = (d) => (d ? new Date(d).toLocaleTimeString('en-IN', { hour: 'numeric', minute: '2-digit' }) : '');
const half = (pct) => `${Number((Number(pct) / 2).toFixed(2))}%`;

export default function Invoice({ sale, onClose }) {
  const cancelled = sale.status === 'CANCELLED';
  const gstRates = [...new Set(sale.items.map((l) => Number(l.gstPercent)))];
  const oneRate = gstRates.length === 1 ? gstRates[0] : null;
  const isManual = (line) => line.itemSource === 'MANUAL';
  const hasManual = sale.items.some(isManual);
  const hasExclusiveManual = sale.items.some((l) => isManual(l) && !l.priceIncludesGst);
  const discountLabel = (line) => {
    const amt = Number(line.discountAmount ?? 0);
    return amt > 0 ? `${money(amt)} (${(Number(line.discountPercent) || 0).toFixed(2)}%)` : '—';
  };

  return (
    <Modal title={`Invoice ${sale.invoiceNo}`} onClose={onClose} wide>
      <div className="invoice invoice-print inv2">
        <header className="inv2-top">
          <div className="inv2-brand">
            <svg className="invoice-logo" viewBox="0 0 64 64" role="img" aria-label="Pharmacy logo">
              <rect x="3" y="3" width="58" height="58" rx="16" fill="#3b7d52" />
              <path d="M27 14h10v13h13v10H37v13H27V37H14V27h13z" fill="#fff" />
            </svg>
            <div>
              <h3>{sale.pharmacyName || 'Pharmacy profile not set'}</h3>
              {sale.pharmacyAddress && <div className="inv2-small">{sale.pharmacyAddress}</div>}
              {sale.pharmacyGstin && <div className="inv2-small">GSTIN: {sale.pharmacyGstin}</div>}
              {sale.pharmacyDrugLicenceNo && <div className="inv2-small">Drug Licence: {sale.pharmacyDrugLicenceNo}</div>}
            </div>
          </div>
          <div className="inv2-title">
            <b>TAX INVOICE</b>
            <span className="inv2-small">Original for recipient</span>
            <span className={'inv2-badge' + (cancelled ? ' bad' : '')}>{cancelled ? 'CANCELLED' : 'PAID'}</span>
          </div>
        </header>

        <section className="inv2-two">
          <div>
            <h4>Invoice details</h4>
            <div className="inv2-small">Invoice No: {sale.invoiceNo}</div>
            <div className="inv2-small">Date: {date(sale.invoiceDate)}</div>
            <div className="inv2-small">Time: {timeOf(sale.invoiceDate)}</div>
          </div>
          <div>
            <h4>Payment details</h4>
            <div className="inv2-small">Mode: {sale.paymentMode ? sale.paymentMode.charAt(0) + sale.paymentMode.slice(1).toLowerCase() : '—'}</div>
            <div className="inv2-small">Status: {cancelled ? 'Cancelled' : 'Paid'}</div>
            {Number(sale.pointsEarned) > 0 && <div className="inv2-small">Points earned: {sale.pointsEarned}</div>}
            {Number(sale.pointsDiscount) > 0 && <div className="inv2-small">Points used: {sale.pointsRedeemed} (−{money(sale.pointsDiscount)})</div>}
          </div>
        </section>

        <section className="inv2-two">
          <div>
            <h4>Customer details</h4>
            <div className="inv2-name">{sale.customerName || 'Walk-in customer'}</div>
            {sale.patientRegNo && <div className="inv2-small">Registration: {sale.patientRegNo}</div>}
            <div className="inv2-small">Mobile: {sale.customerPhone || '—'}</div>
            {sale.customerGstin && <div className="inv2-small">GSTIN: {sale.customerGstin}</div>}
            {sale.customerAddress && <div className="inv2-small">Address: {sale.customerAddress}</div>}
          </div>
          <div>
            <h4>Doctor details</h4>
            <div className="inv2-name">{sale.doctorName || '—'}</div>
            {sale.doctorRegNo && <div className="inv2-small">Registration number: {sale.doctorRegNo}</div>}
          </div>
        </section>

        <section>
          <h4>{hasManual ? 'Item details' : 'Medicine details'}</h4>
          <div className="scroll invoice-table-scroll">
            <table className="inv2-table">
              <thead>
                <tr><th>{hasManual ? 'Item' : 'Medicine'}</th><th>Batch</th><th>Expiry</th><th>HSN</th><th className="r">Qty</th><th className="r">{hasManual ? 'MRP / Rate' : 'MRP'}</th><th className="r">Discount</th><th className="r">GST</th><th className="r">Amount</th></tr>
              </thead>
              <tbody>
                {sale.items.map((l, i) => (
                  <tr key={i}>
                    <td>
                      {l.name}
                      {isManual(l) && (
                        <div className="inv2-small">
                          {l.itemType === 'GENERAL_PRODUCT' ? 'General product' : 'Medicine'} · not in catalogue
                          {l.priceIncludesGst ? '' : ' · rate excl. GST'}
                          {l.remarks ? ` · ${l.remarks}` : ''}
                        </div>
                      )}
                    </td>
                    <td>{l.batchNo}</td><td>{date(l.expiryDate)}</td><td>{l.hsn}</td>
                    <td className="r">{l.qty}{isManual(l) && l.unit ? ` ${l.unit}` : ''}</td><td className="r">{money(l.mrp)}</td><td className="r">{discountLabel(l)}</td>
                    <td className="r">{Number(l.gstPercent)}%</td><td className="r">{money(l.total)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </section>

        <section className="inv2-totals">
          <div><span>Taxable amount</span><b>{money(sale.taxable)}</b></div>
          {sale.interState
            ? <div><span>IGST{oneRate != null ? ` (${oneRate}%)` : ''}</span><b>{money(sale.igst)}</b></div>
            : <>
              <div><span>CGST{oneRate != null ? ` (${half(oneRate)})` : ''}</span><b>{money(sale.cgst)}</b></div>
              <div><span>SGST{oneRate != null ? ` (${half(oneRate)})` : ''}</span><b>{money(sale.sgst)}</b></div>
            </>}
          {Number(sale.roundOff) !== 0 && <div><span>Round off</span><b>{money(sale.roundOff)}</b></div>}
          {Number(sale.pointsDiscount) > 0 && <div><span>Reward points discount</span><b>−{money(sale.pointsDiscount)}</b></div>}
        </section>

        <section className="inv2-grand">
          <b>Grand Total</b>
          <strong>{money(sale.grandTotal)}</strong>
        </section>
        <div className="inv2-small inv2-words">Amount in words: {rupeesInWords(sale.grandTotal)}</div>

        <section className="inv2-foot">
          <div>
            <h4>Terms &amp; Conditions</h4>
            <ol className="inv2-terms">{INVOICE_TERMS.map((term) => <li key={term}>{term}</li>)}</ol>
            <div className="inv2-small">MRP is inclusive of GST.{hasExclusiveManual ? ' For items marked "rate excl. GST", GST is added to the rate.' : ''}</div>
            <div className="inv2-small inv2-by">
              Dispensed by: {sale.dispensedBy || sale.createdBy}
              {sale.pharmacistRegNo && <> · Registered pharmacist Reg. No: {sale.pharmacistRegNo}</>}
            </div>
          </div>
          <div className="inv2-sign">
            <svg viewBox="0 0 40 24" width="40" height="24" aria-hidden="true"><path d="M3 18c6-12 9-14 9-8s-6 12-3 11 8-9 12-9 0 8 5 6 6-5 8-4" fill="none" stroke="#444" strokeWidth="1.6" strokeLinecap="round" /></svg>
            <span>Authorised signature</span>
          </div>
        </section>

        <footer className="inv2-powered">
          <span>Powered by</span>
          <img src="/zavetra-logo.png" alt="" />
          <b>{POWERED_BY}</b>
        </footer>
      </div>
      <div className="row no-print" style={{ marginTop: 12 }}>
        <button className="btn" onClick={() => window.print()}>Print invoice</button>
      </div>
    </Modal>
  );
}

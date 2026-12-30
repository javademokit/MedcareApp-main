/** Saves one printed page (a marksheet or a receipt) as an A4 PDF file. The PDF tools load only when needed. */
export default async function downloadPdf(element, name) {
  const [{ default: html2canvas }, { jsPDF }] = await Promise.all([import('html2canvas'), import('jspdf')]);
  // A fixed window width gives the same page on a phone and on a computer.
  const canvas = await html2canvas(element, { scale: 2, backgroundColor: '#ffffff', windowWidth: 1100, logging: false });
  const pdf = new jsPDF({ unit: 'mm', format: 'a4' });
  let width = 210;
  let height = (canvas.height * width) / canvas.width;
  if (height > 297) { width *= 297 / height; height = 297; }
  pdf.addImage(canvas.toDataURL('image/jpeg', 0.93), 'JPEG', (210 - width) / 2, 0, width, height);
  pdf.save(`${name.replace(/[\\/:*?"<>|]+/g, '-').trim()}.pdf`);
}

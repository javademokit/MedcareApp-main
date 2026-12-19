"""Rebuilds the #pharmacy section of index.html from the screenshots present in assets/pharmacy/."""
import os,re
root=os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
steps=[
 ("Order","Purchase orders","Raise a supplier order and send it as PDF or Excel by email."),
 ("Receive","Purchase invoices and scan","Enter a supplier bill by hand or read it from a photo, then receive stock with batch, expiry and MRP."),
 ("Store","Stock and expiry","Batch-wise stock, FEFO selling and a top-bar bell for expired and near-expiry medicines."),
 ("Bill","New sale bill","Search medicines, add patient, doctor and customer GSTIN, apply limited discounts, and keep the bill if staff switch windows."),
 ("Share","Invoice, SMS and loyalty","Print a GST tax invoice, text the bill to the customer, and give reward points."),
 ("Comply","GST and drug registers","GSTR-1 and GSTR-3B exports, Schedule H and H1 registers, sales and purchase audits."),
]
shots=[
 ("z-dashboard","Daily overview","Sales, purchases and stock alerts","Dashboard for the day: sales, bills, supplier dues and stock to review."),
 ("z-new-bill","Counter billing","New sale bill","Medicine search, patient and doctor details, GSTIN and payment in one screen."),
 ("z-invoice","GST invoice","Printable tax invoice","Invoice with GST split, HSN, batch and expiry, amount in words and the Zavetra footer."),
 ("z-purchase-orders","Purchase","Purchase orders","Order medicines from each supplier and send the order as PDF or Excel."),
 ("z-purchases","Purchase","Purchase invoices","Track supplier bills, balances and payment status."),
 ("z-scan","Purchase","Scan purchase bill","Read a supplier invoice from photos into editable boxes before anything is saved."),
 ("z-stock","Inventory","Stock and expiry","Batches, low stock and upcoming expiries."),
 ("z-gst","GST and compliance","GST and tax","Fix-it checklist, GSTR-1 and GSTR-3B files, and income-tax pack."),
 ("z-loyalty","Customers","Loyalty points","Diamond, Gold and Silver levels with points earned and used."),
 ("z-settings","Settings","Discounts, SMS, email and AI","Staff discount limit, bill SMS, Gmail sending and AI invoice reading."),
 ("z-login","Staff access","Pharmacy sign-in","Role-based entry point for the pharmacy team."),
]
li=''.join(f'<li><span class="wf-num">{i}</span><div><small>{a}</small><strong>{b}</strong><p>{c}</p></div></li>' for i,(a,b,c) in enumerate(steps,1))
figs=''
for fid,k,h,p in shots:
    if os.path.exists(os.path.join(root,'assets','pharmacy',fid+'.png')):
        figs+=f'''
          <figure class="product-screen">
            <div class="product-screen-image"><img src="assets/pharmacy/{fid}.png" alt="Zavetra Pharma {h} screen" loading="lazy" decoding="async"></div>
            <figcaption class="product-screen-caption"><small>{k}</small><h3>{h}</h3><p>{p}</p></figcaption>
          </figure>'''
sec=f'''<section class="section section-soft" id="pharmacy">
      <div class="wrap">
        <div class="section-heading reveal">
          <span class="eyebrow"><span class="eyebrow-dot"></span> Zavetra Pharma</span>
          <h2>From supplier order to GST return, in one workflow.</h2>
          <p>Zavetra Pharma is built by Zavetra Tech &amp; AI and is live at Sri SAI Pharmacy. It is made for retail pharmacies in India: purchasing, batch and expiry stock, GST billing, customer SMS and loyalty, and compliance files.</p>
        </div>
        <ol class="wf-steps" aria-label="Pharmacy workflow">{li}</ol>
        <div class="product-screens pharmacy-screens" aria-label="Zavetra Zavetra Pharma screenshots">{figs}
        </div>
        <p class="screen-data-note">Screens are from a test build with sample data. They do not connect to a live pharmacy system.</p>
        <div class="pharmacy-cta"><a class="button button-dark" href="#sales">Book a Zavetra Pharma demo <span aria-hidden="true">↗</span></a></div>
      </div>
    </section>'''
p=os.path.join(root,'index.html')
s=open(p).read()
s=re.sub(r'<section class="section section-soft" id="pharmacy">.*?</section>',lambda m:sec,s,count=1,flags=re.S)
css='''    .wf-steps { list-style: none; display: grid; grid-template-columns: repeat(auto-fit, minmax(210px, 1fr)); gap: 14px; margin: 0 0 28px; padding: 0; counter-reset: wf; }
    .wf-steps li { display: flex; gap: 12px; padding: 16px; background: var(--surface); border: 1px solid var(--line); border-radius: 16px; }
    .wf-num { flex: none; width: 30px; height: 30px; display: grid; place-items: center; border-radius: 50%; background: var(--green); color: var(--ink); font-weight: 700; }
    .wf-steps small { display: block; color: var(--muted); }
    .wf-steps strong { display: block; margin: 2px 0 4px; }
    .wf-steps p { margin: 0; color: var(--ink-soft); font-size: .92rem; }
'''
if '.wf-steps' not in s: s=s.replace('    .pharmacy-cta {',css+'    .pharmacy-cta {',1)
open(p,'w').write(s)
print('figures:',figs.count('<figure'))

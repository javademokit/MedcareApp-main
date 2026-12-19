# Zavetra Tech & AI Company Website

A standalone, responsive, single-page company and sales-enablement website built with plain HTML, CSS, and JavaScript. It has no package install or runtime dependencies.

## Run locally

Open `index.html` directly in a browser, or serve this folder:

```bash
cd company-website
python3 -m http.server 4173
```

Then visit `http://localhost:4173`.

## Access from GitHub

The `Deploy company website` GitHub Actions workflow publishes this folder to:

`https://javademokit.github.io/MedcareApp-main/`

It deploys automatically when changes to `company-website/` or the deployment workflow are pushed to `main`. You can also start a run from the repository's **Actions** tab using **Deploy company website → Run workflow**.

## Configure before publishing

At the top of the inline script in `index.html`, the supplied sales contact details are configured. Add the recorded-demo URL when it is available:

```js
const SITE_CONFIG = Object.freeze({
  salesEmail: "zavetratech@gmail.com",
  liveDemoVideoUrl: "",
  salesTeamName: "Shyam Yadav",
  phoneDisplay: "+918095042235",
  phoneNumber: "+918095042235",
  whatsappNumber: "918095042235",
  officeAddress: "SBR Keerthi, Old Madras Road, Bengaluru"
});
```

- `salesEmail` receives email-only demo inquiries through FormSubmit. Confirm the FormSubmit activation email before expecting the form to deliver messages.
- `liveDemoVideoUrl` enables the recorded-video link. Only HTTP and HTTPS URLs are accepted.
- The sales contact is Shyam Yadav. Phone and WhatsApp display `+918095042235`.
- The footer shows the sales contact, mobile, WhatsApp, office address, and email link.
- The form collects only the visitor's email address and sends it through FormSubmit to the configured sales inbox. FormSubmit processes submissions; they are not saved to this public GitHub repository. The sales inbox must confirm FormSubmit's first activation email. Do not include patient or sensitive health information.

## Product scope represented

- **Medcare CRM:** patient and appointment workflows, doctor consultations, patient portal, nursing and ward operations, diagnostics, billing, discharge, insurance, emergency, and ambulance workflows.
- **Payroll Desk:** salary structures, attendance, leave, doctor shifts, overtime reviews and payouts, payslip snapshots, and scheduled monthly payroll.
- **Pharmacy Desk:** batch inventory, FEFO selling, purchase receiving, point-of-sale billing, prescription schedule controls, role-based access, and audit trails.
- **Medora AI:** source-referenced knowledge-base Q&A, appointment assistance with a local Ollama model option, Kafka retries/dead-letter handling, and email/SMS notification workflows.

The dashboard and product tour are illustrative sales examples, not live integrations or real records. Confirm product availability, security controls, integrations, and deployment requirements with the team before making customer commitments.

The project dashboard selector includes sample previews for Pharmacy Desk, Medcare CRM, Payroll Desk, and Medora AI. A separate Pharmacy Desk section showcases supplied dashboard, purchases, stock and expiry, point-of-sale, and sign-in screens from a local build. Review visible account labels, supplier and invoice details, dates, and sample totals before public deployment. The site does not start or connect to those application servers.

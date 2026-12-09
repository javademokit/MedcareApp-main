# Changelog

## Unreleased

- Added supplier validation, duplicate checks, soft deactivation and a legacy-data validation report.
- Added purchase totals, taxes, payment status, purchase details, filters, payment recording and audited voids with stock reversal.
- Added a standalone stock `.xlsx` template and base-unit quantity/rate parsing; imports use the existing GRN transaction path.
- Added purchase daily, monthly and vendor summaries and dashboard purchase cards.
- Added monthly/yearly supplier-wise purchase and sales totals, including paid/outstanding purchase amounts, sales bills, units and billed sales.
- Moved medicine catalogue actions to Medicines and added separate stock-template download on Purchases.
- Added automatic creation of unmatched medicine records during Admin/Manager stock imports and supplier-specific invoice details.
- Added branch-scoped medicine orders with review, Excel export and SMTP email to an existing supplier.

### Backup and migration notes

- No existing supplier, purchase or stock records were rewritten or deleted. New MongoDB fields are additive.
- Back up and verify the MongoDB database before deploying against real pharmacy data.
- The existing unconditional supplier/invoice unique index is retained; voiding does not free an invoice number for reuse.

### Known limitations

- Stock import currently supports one selected supplier invoice per workbook and commits immediately after validation.
- Multi-invoice grouping, import-batch audit records and downloadable row error reports remain to be implemented.
- Report exports, a supplier ledger and on-account payments remain to be implemented.
- Supplier sales are attributed to the sold batch's supplier. For historical sales this uses the batch's current supplier, so a batch containing stock from multiple suppliers cannot be split accurately. Sales are GST-inclusive billed amounts; sales less purchases is not accounting profit.

# Billing firms — two firm names / GSTINs in one business

## Intent
One courier business (one company account) bills under two legal firms, each with its own
firm name and GSTIN. The user picks which firm a TBB customer invoice is issued under, at
billing time. Bookings, LR/docket and other prints are not affected.

## Goals
- A "Billing firms" panel on the TBB Billing page to manage extra billing firms: firm name, GSTIN, address, phone/e-mail,
  invoice prefix, active flag.
- Company Profile stays the default firm (today's name, GSTIN, `BIyymm-0001` series).
- Generate Invoice: a "Bill from" firm dropdown, default = Company Profile.
- The invoice stores the chosen firm (id + snapshot of name, GSTIN, address) so reprints never
  change even if the firm is edited later.
- Invoice print and invoice e-mail show the invoice's firm name, GSTIN, address.
- Each extra firm has its own invoice number series: `<PREFIX>yymm-0001`, counted per firm.

## Non-goals
- No firm on bookings; LR/docket, shipment copy, performa bill, receipts, DRS, manifest keep
  Company Profile.
- No report split by firm.
- No changing the firm of an already generated invoice (cancel and regenerate instead).

## Approaches considered
- A. Firm on booking, invoice follows booking — rejected by user: choice should be at billing only.
- B. Firm picked at booking and at invoice separately — rejected, same reason.
- C. **Firm picked at invoice generation only** — chosen (user: "should be at billing only").
- Pick at print time only — dropped: nothing stored, reprints drift, no per-firm series.

## Decided
- Pick at billing only; own invoice series per firm; reports stay combined.

## Builder's calls (my proposals)
- Table `billing_firms` (company scoped, unique prefix per company, GSTIN validated like
  Branch). Migration V171 also adds nullable `billing_firm_id`, `firm_name`, `firm_gstin`,
  `firm_address` to `customer_invoices`. Null firm = Company Profile (all existing invoices).
- Prefix: 2–6 uppercase letters/digits, not `BI` (reserved for the default series).
- Auto billing-cycle job keeps using the default firm.
- Deactivated firms hidden from the dropdown; old invoices still print their snapshot.
- Managed on the TBB Billing page (Billing firms button), add/edit by COMPANY_ADMIN only; anyone with CUSTOMER_BILLING_READ can list them to pick one.

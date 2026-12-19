# Bulk Shipment Booking from Excel — Design

Date: 2026-12-19
Status: draft, awaiting approval

## Intent

Operators book many shipments at once from one Excel file instead of typing each into
Quick Booking. Two kinds of file:

- **TBB customer booking** — operator picks one TBB (business) customer on screen; the
  file holds only receivers and parcels. That customer is the sender of every row and
  its rate card prices the freight, exactly as Quick Booking does when a TBB customer
  is picked.
- **Normal (cash) booking** — no customer picked; every row carries its own sender.
  Payment mode PAID; freight from the standard rate masters; branch wallet charged
  per booking, same as a single cash booking today.

After upload the rows show in an editable table. Every problem shows on its row and
cell. The operator fixes cells in the table (no re-upload needed), then books.

## Goals

- Upload `.xlsx`, see all rows in a table with errors marked per cell.
- Edit any cell in the table; that row is re-checked and re-priced.
- See each row's calculated freight before booking.
- Book all valid rows; each row booked on its own (per-row booking, user's choice).
- See the result per row: shipment number, or why it failed. Failed rows stay
  editable for another try.
- Invoice number, invoice value, sender GSTIN, receiver GSTIN columns (user asked).
- Download a blank template for each mode.

## Non-goals

- No rate changes. Pricing rules are the existing ones, unchanged.
- No new booking rules. Bulk booking never accepts a row single booking would refuse.
- No saved drafts on the server: the table lives in the browser until booked. Closing
  the page loses unbooked rows (warn before leaving with unbooked rows).
- No CSV, no `.xls` (old Excel) in this version.
- No mixing TBB and cash rows in one file.
- No crossing routes, MSRTC flow, appointment delivery, COD/DOD in bulk rows. These
  stay single-booking features.

## Anti-goals

- A row booked twice (double click, retry after partial failure). Booked rows lock
  and are never sent to Book again.
- Bulk path drifting from single booking: validation, pricing, wallet and E-Way Bill
  logic must be the same code single booking runs, not a copy.

## Approaches

- **A. Backend parses Excel, screen edits, per-row booking (chosen).** `parse`
  endpoint reads the file with Apache POI (already a dependency) into rows;
  `validate` runs the existing `ShipmentService.preview` per row and returns cell
  errors plus freight; `book` runs the existing `ShipmentService.create` per row,
  each in its own transaction, returning per-row results. Reuses every rule. Cost:
  a late failure (wallet ran out, number clash) books the other rows and leaves the
  failed one for the operator — accepted, it is what the user picked.
- **B. Same, all-or-nothing.** One failing row stops the whole file. Rejected by the
  user; also would need the cash wallet debit (done after each booking commits)
  reworked.
- **C. Browser parses Excel (SheetJS).** New frontend dependency and the column rules
  live away from the backend checks. No gain over A.

## How it works

### Screen

New page **Bulk Booking** (route `shipments/bulk`, sidebar under Shipments, own menu
tick `bulk-booking`, same writer roles as Quick Booking).

1. Mode toggle: *TBB customer* / *Normal (cash)*.
2. TBB mode: customer picker (TBB / business customers). Required before upload.
3. Booking branch: the user's branch, same rule as Quick Booking.
4. *Download template* button (mode's columns, one example row, header notes).
5. *Upload Excel* (`.xlsx`).
6. Table: one row per Excel row. Row number from the file. Cells with errors red,
   message on hover and in a row-level error column. Freight column. Status column
   (Ready / Error / Booked `SHP…` / Failed: reason).
7. Filters above table: All / Errors / Ready / Booked. Delete-row button per row.
8. Summary bar: N rows, N ready, N with errors, total freight of ready rows.
9. *Book N ready rows* button — enabled when at least one row is ready and no
   validation is in flight. My call: rows with errors are skipped, not blocking; the
   button says how many will be booked. (User said "if any issue show there and able
   to edit" — operator can still fix them first.)
10. After booking: booked rows lock (read-only, green, shipment number shown),
    *Print booked* button prints copies of the booked shipments with the existing
    `printShipmentCopies`.

### Columns

Common (both modes):

| Column | Required | Notes |
|---|---|---|
| Shipment No | no | manual shipment number; blank = auto |
| Receiver Name | yes | |
| Receiver Phone | yes | 10 digits |
| Receiver Address | yes | |
| Receiver Pincode | yes | must be serviceable |
| Receiver Area | no | needed only when the pincode has several areas; matched by name |
| Service Type | yes | matched against the service type master by name or code |
| Type | no | `PARCEL` (default) or `DOCUMENT` |
| Pieces | yes | whole number ≥ 1 |
| Weight (kg) | yes | > 0 |
| Invoice No | no | several separated by `,` |
| Invoice Date | no | |
| Invoice Value | yes | also the declared value, as in Quick Booking |
| Sender GSTIN | no | GSTN checksum checked |
| Receiver GSTIN | no | GSTN checksum checked |
| HSN Code | no | |
| E-Way Bill No | when invoice value is over the company E-Way Bill threshold | |
| Remarks | no | |

Cash mode adds, before Receiver Name: **Sender Name, Sender Phone, Sender Address,
Sender Pincode** (all required).

TBB mode has no sender columns: sender name, address, phone and pickup pincode come
from the picked customer, and the payment mode is the customer's default payment
mode — the same mapping Quick Booking uses (CREDIT→TBB, TOPAY→TOPAY, PAID→PAID,
none→TBB). `businessCustomerId` is set to the customer.

Header matching ignores case, spaces and column order; unknown columns ignored;
a missing required column is a file-level error naming the column.

### Row → booking

Each row becomes the same `CreateShipmentRequest` Quick Booking builds: one item
(`Document`/`Parcel`, quantity = pieces, weight, declared value, HSN), `gst` block
with invoices and the two GSTINs, `ewayBill` block when an E-Way Bill No is given,
`deliveryType = DOOR`, `invoiceValue = declaredValue = Invoice Value`.

### Endpoints (all under `/api/v1/shipments/bulk`, permission `SHIPMENT_CREATE`)

- `GET template?mode=TBB|CASH` — `.xlsx` template.
- `POST parse` (multipart `file`, `mode`) — returns `rows[]` of raw cell text keyed
  by column, with the Excel row number, plus file-level errors. Nothing validated
  beyond reading. Limit: 500 data rows (my call; larger file refused with a message
  to split it); 5 MB.
- `POST validate` (`mode`, `customerId?`, `branchId`, `rows[]`) — for each row:
  resolve master names to ids, build the request, run `ShipmentService.preview`.
  Returns per row `{ rowNo, errors: [{column?, message}], freight, netAmount,
  ewayBillRequired }`. Business errors from preview are mapped to the column they
  concern where known, otherwise row-level. Screen validates all rows after upload
  and only the edited row after an edit (debounced).
- `POST book` (same body, only ready rows) — for each row, in file order:
  re-validate, then `ShipmentService.create` in its own transaction. Returns per row
  `{ rowNo, shipmentId?, shipmentNumber?, error? }`. One row failing never rolls
  back another. Requests from the screen are sent in chunks of 50 rows so progress
  shows and no single HTTP call runs long.

Also check inside one file: duplicate Shipment No between rows → error on both.

### Tenancy and security

Same as single booking: company filter, branch scope, customer looked up with
`findByIdWithinCompany`. Uploaded file is parsed in memory and not stored.

## Left to the builder

- Exact table component (reuse existing table/grid styles; `item-entry-grid` is a
  precedent for editable cells).
- Mapping each preview `BusinessRuleException` message to a column.
- Template styling.
- Menu tick seed migration (next free number, currently V192) following
  `V178__shipment_tick_seed.sql`.

## My calls (please check)

1. Rows with errors are skipped when booking, not blocking the rest.
2. 500-row limit per file, sent to Book in chunks of 50.
3. TBB mode uses the customer's default payment mode, as Quick Booking does.
4. Invoice Value is required and doubles as declared value.
5. No server-side draft; leaving the page warns if unbooked rows remain.
6. Crossing, MSRTC, appointment, COD/DOD not supported in bulk.

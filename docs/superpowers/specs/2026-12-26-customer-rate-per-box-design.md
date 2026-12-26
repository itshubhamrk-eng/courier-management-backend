# Business customer box rates (like CP rates, per box)

Date: 2026-12-26. Size: medium change. Replaces the earlier zone-based draft of this file.

## Intent
Some business (TBB) customers, e.g. Jockey, pay a fixed amount **per box**, different for each destination **district**. A company admin uploads the customer's rate sheet against that customer once; every booking for that customer then prices itself from it. It must work **the same way CP rates (District Level Freight) work**, with one difference: a rate per box instead of per-kg weight slabs.

## Decided with the user
- **No zones** for this. Setting up zones per customer is too long.
- **Rate type on the customer**: `PER_KG` (default, every existing customer; today's zone rate cards, unchanged) or `PER_BOX`.
- **Per box rate = fixed rupees per box, by destination district**, for one customer. Whatever the box weighs.
- **Box count = number of packages** entered at booking.
- **Same as CP rates otherwise**: one row per customer + district with Rate per box, ODA applicable, ODA charge, Active/Inactive; own list screen with add/edit/delete; Excel upload with preview then import. Everything else in the booking's price (company charges, fuel, GST, round-off…) is applied exactly as it is for a CP-rate booking.
- **Upload the customer's own sheet as-is**: Jockey's file (`Sr. No., Location1, Locality, City, Pin Code, Rate Per Box`) must import. Pin Code gives the district; a `District` column, if present, is used directly.

## How it works
- New table `customer_box_rates`: company, customer, district, rate_per_box (> 0), oda_applicable, oda_charge (>= 0), status, audit columns; unique (company, customer, district) among non-deleted rows.
- `customers.rate_type` (`PER_KG` / `PER_BOX`, not null, default `PER_KG`).
- Freight calculation (`FreightCalculationServiceImpl.calculate`, the single place booking, booking edit and the live preview price freight) for a `PER_BOX` customer:
  - destination pincode -> district (same lookup CP rates use);
  - that customer's ACTIVE box-rate row for the district; none -> 422 "No box rate for <customer> to <district>. Add it under Customer Box Rates before booking.";
  - freight = number of packages x rate per box; packages missing or 0 -> 422 "Enter the number of boxes.";
  - ODA charge from the row when the destination is ODA and the row's ODA is applicable (same rule as CP rates);
  - result says rate source `CUSTOMER_BOX`, boxes and rate per box, so the booking summary shows "3 boxes x ₹300" instead of Rate/KG.
- `PER_KG` customers and walk-in/CP bookings: unchanged.
- Number of packages has to reach the freight calculation from every caller (booking, booking edit/recalculation, the `/district-level-freight/calculate` preview); add it where missing.

## Upload rules (preview shows everything, writes nothing; import writes)
- Columns found by header text, like the CP import. Needs `Rate Per Box` and either `Pin Code` or `District`. Optional `ODA Applicable`, `ODA Charge` (defaults: applicable, same default charge as CP rates). Other columns are ignored.
- Unknown pincode or district -> that row is an error, the rest still import.
- Two rows resolving to the **same district with different rates** -> error for that district, nothing saved for it, preview names the rows (e.g. Kolhapur: ₹250 and ₹300). Same district, same rate -> one row, fine. *(My call: the user was asked and did not pick; refusing is the safe default — the user fixes the sheet and re-uploads.)*
- Re-upload updates existing district rows for the customer and adds new ones; it does not delete districts missing from the sheet.

## Screens
- **Customer Box Rates** (Business Customer menu, next to the rate pages; same permissions as customer rates): pick customer -> list of district / rate per box / ODA / status, add/edit/delete, Upload Excel (preview -> import), download template.
- **Customer form**: Rate type (Per KG / Per Box). Company admin only, like other rate settings.
- **Booking summary** (TBB booking and anywhere the customer freight shows): "N boxes x ₹rate" for per-box customers.

## Non-goals
- Per-store or per-pincode rates; box-weight slabs; per-box for CP/walk-in bookings.
- Re-pricing past bookings when rates or rate type change.
- Zones for per-box customers.

## Left to the builder
- Flyway version: V201 (main and every remote branch stop at V200 on 2026-12-26); re-check before merge.
- Exact screen layout, copying the District Level Freight screens.
- Tests: per-box freight, ODA, missing district rate, zero boxes, PER_KG unchanged; upload with Jockey-style columns, unknown pincode, conflicting district rates, re-upload; customer rate type; frontend list, upload preview and booking summary label.

## Addendum 2026-12-26: rates are From district -> To district

User: "this rate should be from a district, should select district, and then upload xlsx".
- A box rate row is customer + **From district** + To district + rate per box (+ ODA, status). One live row per customer + From + To.
- Box Rates page: pick customer, then **From district**, then upload the sheet (or add rows by hand). The sheet is unchanged: Pin Code / District gives the To district. Upload, preview, conflict and re-upload rules apply per customer + From district.
- Booking: From district = the booking branch's district — its `home_district_id` when set, else the district of the branch's postal code (pincode master). A branch with neither: 422 "Branch <code> has no district. Set its pincode before booking per-box customers."
- No row for the pair: 422 "No box rate for <customer> from <from district> to <to district>. Add it under Customer Box Rates before booking."
- Existing rows from before this change keep from_district_id NULL and never price; the page shows "From: not set" so the admin re-enters them (my call; prod has no rows yet, V201 not deployed).

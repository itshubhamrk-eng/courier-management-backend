# CP box rates — design

Date: 2026-12-28 · Status: approved 2026-12-28

## Why

Some CPs are quoted per parcel, not per kg. Example: the quotation to Irshad Bagwan
(CP, Satara) prices each parcel by destination (Kolhapur ₹150, Nagpur ₹350, ...) with
ODA ₹350. Today a CP's rates are District Level Freight rows (CP → district, per-kg
slabs), with no per-box option. Business customers already have per-box rates
(Customer Box Rates, V201/V203); CPs need the same.

## Goals

- A CP can be switched to **Per Box** as a whole (decided by the user: one switch per CP).
- A per-box CP has its own rate per **To district**: rate per box, ODA applicable
  (default Yes), ODA charge (default ₹250), status.
- Booking at a per-box CP with no business customer: freight = boxes × rate, plus ODA
  when both the rate and the destination are ODA.
- Rates are set on a screen and by Excel upload, one rate per district (no region groups).

## Non-goals

- No From district: the CP is the From.
- No region/group pricing, no TAT, no minimum chargeable weight, no volumetric rule.
- No change to business-customer pricing, the mobile app, wallets or billing flows.

## Approaches

1. **Rate type on the branch + new `cp_box_rates` table (chosen).** It mirrors the
   customer design: `branches.rate_type` (PER_KG default / PER_BOX) and a table keyed
   CP + To district. Clean, the same rules as customers, and existing CPs are untouched.
2. Add a per-box column to District Level Freight rows. This mixes two pricing models
   in one row and slab screen, and makes the "whole CP" switch implicit. Rejected.
3. Reuse `customer_box_rates` with a nullable branch id. This blurs two owners in one
   table and complicates the import. Rejected.

## Behaviour

- **Rate type:** set in the branch create/edit form, shown only for CP branches. Default
  Per Kg. The branch view shows it.
- **Pricing order at booking:**
  1. A business customer is picked: the customer's own rules (per-box or zones), as
     today. The CP's rate type is ignored.
  2. The CP is Per Box: CP box rate for the destination district. No rate means the
     booking is refused: "No box rate for CP <code> to <district>. Add it under CP Box
     Rates before booking." There is no fallback to District Level Freight or to the
     home-district lane.
  3. Otherwise: today's per-kg flow, unchanged.
- **Box count:** required ("Enter the number of boxes.") as for per-box customers.
- **One live row per CP + district**, enforced in the service (soft-deleted rows kept),
  the same as customer box rates. Inactive rows don't price.
- **Excel import:** the same template and rules as Customer Box Rates: District or Pin
  Code (District wins), Rate Per Box, ODA Applicable, ODA Charge. Preview, then save.
  Mixed rates for one district are refused for that district.
- **Screen:** "CP Box Rates", next to Customer Box Rates. Pick the CP, then list, add,
  edit, activate/deactivate, download the template, upload. Company users only.
- **Permissions:** the same as District Level Freight (a CP's other rate card): company admin writes, any signed-in user reads. Builder's call, since CP rates are not customer rates.

## Data

- `V204__cp_box_rates.sql` (check the number is still free before pushing):
  `ALTER TABLE branches ADD COLUMN rate_type VARCHAR(10) NOT NULL DEFAULT 'PER_KG'`,
  plus `cp_box_rates` (company_id, branch_id, district_id, rate_per_box, oda_applicable,
  oda_charge, status, audit columns, index `(company_id, branch_id, district_id)`).

## Left to the builder

- Module placement and class names (follow `customerpricing` box-rate classes).
- Whether the import service shares code with the customer import.
- Frontend menu position.

# Business customer rate type: Per KG or Per Box

Date: 2026-12-26. Size: small-to-medium change.

## Intent
Some business (TBB) customers are billed by the box, not by weight. A company admin sets, once per customer, whether that customer's freight is worked out **per kg** (today's zone weight slabs) or **per box** (a fixed rupee amount per box for each zone). Every booking and every billing recalculation for that customer then uses the matching method automatically.

## Decided with the user
- **Rate type lives on the customer**: `PER_KG` (default, every existing customer) or `PER_BOX`.
- **Per box = one fixed amount per box per zone**, whatever the box weighs. No box-weight slabs.
- **Box count = number of packages** entered at booking.
- **All other charges stay** for per-box customers: docket, mathadi, packing, ODA, fuel % (worked on the box freight) and FOV %.
- Approach A (chosen over a rate type per zone, and over reusing the kg slabs as box rates).

## How it works
- `customers` gets `rate_type` (`PER_KG` / `PER_BOX`, not null, default `PER_KG`).
- `zone_rates` gets `rate_per_box` (decimal, nullable, must be > 0 when set).
- `ZoneRateService.calculate` (the single place booking and billing price a customer shipment):
  - PER_KG: unchanged.
  - PER_BOX: freight = number of packages × `rate_per_box`. Minimum chargeable weight and weight slabs are ignored for the price. Chargeable weight is still reported as today (actual weight vs minimum) so loads and reports stay as they are. Fuel %, FOV, docket, mathadi, pack, ODA as today.
  - PER_BOX with no box rate on that zone: clear 422, e.g. "Zone 'Pune' has no rate per box. Set one in the customer's rates before booking."
  - PER_BOX with no/zero packages: 422 "Enter the number of boxes."
- The quote/calculate response says which method was used (rate type, boxes, rate per box) so the booking summary and billing can show "3 boxes × ₹150" instead of "₹/kg".
- Number of packages has to reach `calculate` from every caller (booking freight calculation, billing recalculation); add it to the quote command where missing.

## Screens
- **Customer rate setup** (`customer-rate-edit`, `quick-rate-card`): a Rate type choice (Per KG / Per Box) for the customer. Per KG shows the weight slabs as now. Per Box shows a single "Rate per box (₹)" field per zone and hides the slabs and the minimum chargeable weight.
- **Booking summary** (TBB booking, consignment booking, anywhere the customer quote is shown): label shows boxes × rate per box for per-box customers.
- **Excel rate import**: a "Rate per box" column; required for rows of a per-box customer, ignored for per-kg.
- **Copy zone to another customer**: copies `rate_per_box` too.
- Customer rate type changes are company-admin only, same permission as editing customer rates.

## Non-goals
- Box-weight or box-size slabs, per-box rates by box type.
- Per-box pricing for walk-in (non-customer) bookings or district/CP rates.
- Re-pricing past bookings when a customer switches rate type (only new bookings and explicit recalculation use the new type).

## Left to the builder
- Flyway version: main is at V200, but open PRs already use up to V301 — pick the next free number above every open PR (V302 at time of writing) and check again before merge.
- Exact field placement and wording on the rate screens, following the existing screen style.
- Tests: calculate for PER_KG unchanged; PER_BOX freight, all extra charges, missing box rate, zero boxes; import and zone copy carry the box rate; frontend form switches fields by rate type.

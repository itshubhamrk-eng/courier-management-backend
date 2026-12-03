# Copy a business customer's pricing setup to another customer

Date: 2026-12-03. Size: small change (one endpoint, one dialog).

## Intent
A company admin onboarding a new TBB (business) customer with the same terms as an existing
one currently re-enters every zone, its districts/cities and its rate card by hand. Add a
"Copy rates from another customer" action that clones the whole setup in one step.

## Goals
- Copy, from source customer A to target customer B: every pricing zone, each zone's
  locations (district, optional city), and each zone's live rate card (header + slabs).
- One transaction: B ends up fully copied or untouched.
- Clear error naming exactly what clashed when the copy is refused.

## Non-goals
- No copy of the customer itself, addresses, bookings or invoices.
- No selective copy (pick some zones) and no "rates only onto existing zones" mode.
- No overwrite/merge of B's existing zones.
- No booking-flow changes (booking integration with zone rates is separate).

## Constraints (from the existing module, MEMORY/modules/business-customer.md)
- Only BUSINESS customers; source and target must be different, live and in the caller's company.
- Zone name unique per customer (case-insensitive, live rows). A location may not sit in two
  zones of one customer; a whole-district entry overlaps any city in that district
  (`ZoneLocation.overlaps`). These rules apply to B after the copy.
- Writes are COMPANY_ADMIN only; reads authenticated. Soft delete: uniqueness is checked over
  live rows in the service, not by DB keys.
- Follow the pattern of `POST /district-level-freight/copy`.

## Approaches
- **A. One backend endpoint (chosen).** `POST /api/v1/pricing-zones/copy` with
  `{ sourceCustomerId, targetCustomerId }`, transactional. Atomic, reuses the service's own
  validation, matches the branch freight copy.
- B. Screen orchestrates existing zone/location/rate calls. Rejected: not atomic, slow, a
  failure leaves B half copied.

## Decided behaviour
- **Conflicts are all-or-nothing** (our proposal, accepted with plan A): if any source zone
  name already exists on B, or any source location overlaps a location B already uses, nothing
  is copied. Response is a 422 business-rule error listing each clashing zone name / location.
  Otherwise B's existing zones are untouched and the copies are added.
- **Catch-all zones (added after reading the code, builder's call flagged for review):** every
  new BUSINESS customer is auto-given two fallback zones, "Rest of Maharashtra" and
  "Out of Maharashtra" (`CatchAllZoneProvisioningListener`, `PricingZone.fallbackScope`), with no
  locations and initially no rate. So the target nearly always already has them and the
  name-clash rule must not apply to them. Rule: a source fallback zone's rate card is applied
  to the target's fallback zone of the same scope (created if the target lacks it). It is a
  conflict only if that target fallback zone already has a rate card.
- Only ACTIVE source zones are copied (as ACTIVE). A copied rate keeps its effective window and
  its status (an inactive source rate is saved, then deactivated). A source zone with no rate
  card is copied as a zone with its locations and no rate.
- A source with no zones returns a 422 ("nothing to copy").
- Response: number of zones, locations and rate cards created.
- Audit and permissions: reuse the PRICING_ZONE create permission/audit action (builder to
  confirm the exact constant).
- UI: "Copy rates from…" button on the customer Rates screen (`/business-customer/rates`),
  opening a dialog with source and target customer pickers (business customers only),
  a summary of what will be copied, then success/error toast. Target pre-filled when launched
  from a customer's own zone list.

## Left to the builder
Exact DTO/class names, permission and audit constants, dialog layout, and tests
(service-level conflict cases: duplicate name, overlapping district/city, empty source,
same customer, non-business customer, cross-company).

## Addendum: several targets at once (requested after the first build)

One source, a multi-select of targets, one click. Each target is handled independently (all-or-nothing per target, builder's call): a clash refuses only that target and the response lists each target's counts or reason. Implemented as `PricingZoneCopyFanOut` over the single-target service; a repeated target is copied once; authorization failures abort the whole request instead of being reported per target.

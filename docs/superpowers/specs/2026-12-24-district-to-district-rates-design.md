# District to District Freight and CP Rate Level — Design

Date: 2026-12-24. Status: draft for approval.

## Intent

Today every rate is set per booking station: **From Station (branch / CP) → destination
district** (or destination state as a fallback), in District Level Freight. With many CPs
in the same district, the company has to repeat the same rates for each one.

The company wants to set a rate once **per pair of districts** (From District → To District)
and let a CP use it. Each CP gets a **Rate level** setting:

- **Self** (default) — the CP prices from its own rates, exactly as today.
- **District** — the CP's **own rates still come first** whenever it has one for the
  destination ("if CP-level rates are set up, only CP level works" — the user's decision).
  District-to-district rates for its home district only **fill the gaps**: destinations the
  CP has no own rate for.

Success: an admin enters one district-to-district rate, switches a CP to District, and that
CP's bookings to destinations it has no own rate for price from it; its own rates are
untouched; every other CP behaves exactly as before.

## Goals

1. A new screen **District to District Freight**, separate from District Level Freight
   (the user chose a separate screen over mixing both in one list).
2. A **Rate level** setting (Self / District, default Self) per branch.
3. A **Home district** per branch, picked from the district master, so "its district" is
   a real link rather than the current free-text `branches.district`.
4. Booking-time pricing that follows the setting, with the fallback below.

## Non-goals

- No change to TBB customer zone pricing: when it applies, it still wins first.
- No change to manual Rate/KG pricing (`calculateManual`) beyond it reading ODA as today.
- No change to existing District Level Freight rows, screens or import.
- No automatic migration of existing per-CP rates into district rates.

## Anti-goals

- A CP left on **Self** must price exactly as today, with no new error paths.
- Switching a CP to District must never change a price the CP already has an own rate for,
  and never block a booking that would have priced before.

## Approaches considered

1. **Extend District Level Freight** — one table, each row "From Station" or "From
   District"; one screen with a filter. Least code; mixes two kinds of rows in one list.
2. **Separate screen and table** — chosen by the user. Clear separation; repeats the slab,
   ODA, list, form and import code, which the build should share where it cheaply can.

## Data

New table `district_to_district_freight` (company-owned, soft-delete, same audit columns as
`district_level_freight`):

- `from_district_id` (required) — district master id.
- Exactly one of `to_district_id` / `to_state_id` — same district-or-state rule as today.
- The same six slab rates (`rate_1_to_15` … `rate_1501_to_2000`), `oda_applicable`,
  `oda_charge` (default 250), `status` (ACTIVE / INACTIVE).
- Unique: (company, from_district, to_district) and (company, from_district, to_state).

`branches` gets:

- `home_district_id` (nullable, district master id).
- `rate_level` VARCHAR(20) NOT NULL DEFAULT `'SELF'` — values `SELF`, `DISTRICT`.

One Flyway migration, next free number (V200 at time of writing; check origin/main first).
Existing branches all become SELF, so nothing changes on deploy.

## Pricing at booking (`FreightCalculationServiceImpl.calculate`)

Order, after the destination pincode resolves to district/state as today:

1. TBB customer zone (unchanged).
2. Its own District Level Freight: destination district, then destination state
   (unchanged — for a Self CP this is the whole lookup, as today).
3. Only if step 2 found nothing, and the branch has `rate_level = DISTRICT` and a
   `home_district_id`:
   a. active district-to-district rate home district → destination district;
   b. else active rate home district → destination state.
4. Else the existing "no rate" error, unchanged wording.

Slab choice, ODA rule, max weight and the result shape are the same as today. The result
records which source priced it (`STATION_DISTRICT`, `STATION_STATE`, `DISTRICT_DISTRICT`,
`DISTRICT_STATE`) so the booking screen preview can say "District rate: Pune → Nagpur".

The live preview endpoint uses the same method, so preview and booking always agree.

## Screens

**District to District Freight** (new, menu next to District Level Freight, same roles:
list for COMPANY_ADMIN and BRANCH_MANAGER, create/edit/delete/import COMPANY_ADMIN only):

- List: From District, To (district or state), the six slabs, ODA, status; filter by From
  District, To District/State, status; search.
- Create / edit form: From District, To District **or** To State, six slabs, ODA, status.
- Excel import: same sheet layout as the District Level Freight import, with the first
  column read as **From District** (by name, case-insensitive). Upsert on the same pair;
  a pair repeated within one file is an error, as today.

**Branch form** (create / edit / view):

- **Home district**: dropdown from the district master; pre-filled from the branch's
  pincode when it resolves to a district, editable.
- **Rate level**: Self / District, default Self. Choosing District without a home district
  shows "Choose the home district first" and cannot be saved.

## Calls made while writing (check these)

- **Who may change Rate level / Home district:** COMPANY_ADMIN only (enforced in the
  backend and the form), so a CP cannot choose its own pricing.
- **Which branches:** the two fields show and apply for CP branches only; every other
  branch type is always Self (backend ignores/refuses DISTRICT for non-CP).
- **Editing an old booking** re-prices it with the rates and setting in force at the edit,
  the same as today when rates change. No per-shipment snapshot.
- **Manual Rate/KG booking** at a District CP: ODA comes from its own lane as today; if it
  has none, from the district rate (step 3 order), so ODA is not silently zero.

## Permissions

Reuse the District Level Freight read/write rules (READ for COMPANY_ADMIN and
BRANCH_MANAGER, WRITE for COMPANY_ADMIN). Branch fields follow the branch form's existing
edit rights.

## Testing

- Backend: pricing order (each of steps 1–4, including District CP with no district rate
  falling back to own rates, and Self CP ignoring district rates); unique pair rules;
  import upsert/duplicate; migration default SELF.
- Frontend: list, form validation (district xor state; Rate level District needs home
  district), branch form fields, menu entry.

## Left to the builder

Code sharing between the two freight modules, exact component layout, list page size,
and whether the import template is a downloadable file.

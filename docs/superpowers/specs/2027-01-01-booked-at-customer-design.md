# Booked at Customer — pickup manifest to own hub

Date: 2027-01-01 · App: Ambox (backend + website + mobile app) · Approach chosen: **A** (reuse manifest + receive)

## Intent

A hub user often books at the customer's premises: books, prints the label, sticks it on the
parcel, then carries the parcels back. Today the server treats every hub booking as already
sitting at the hub, so it can go straight onto a vendor manifest or DRS even if nobody has
brought it in. The owner wants proof that each parcel physically reached the hub: the hub user
makes a manifest to their own hub, the hub receives it by scanning every label, and only then
does the normal process start.

## Goals

- Every booking screen (website Consignment Booking, Instant Booking; mobile app booking) gets a
  choice **Booked at: Hub / Customer**.
- **Hub** = exactly today's behaviour.
- **Customer** = parcel is "awaiting pickup to hub": it cannot go on any normal outbound manifest
  (vendor, CP, hub transfer) or DRS until received at the hub.
- The same hub user creates a **Pickup to my hub** manifest (from customer location to their own
  hub) listing their awaiting parcels — on website and app.
- The hub receives that manifest by scanning every label on the existing receive screens
  (website Hub → Manifest Receive; app Quick Scan). Each scanned parcel becomes
  READY_FOR_MANIFEST at the hub — the same state a parcel from a CP reaches today — and from there
  the current process (vendor manifest, hub transfer, DRS, delivery, POD) runs unchanged.
- Unscanned labels stay awaiting and show as short, like today's receive.

## Non-goals

- No change to label printing (already works on web and app).
- No change for CP and branch bookings; the choice is only offered when the booking branch is a HUB.
- No new pickup-request / PDP workflow (the existing Pickup module is not used).
- Bulk Booking (Excel) keeps booking as Hub (my call; hub field bookings are single bookings).
- No change to pricing, TBB masking, Rate Not Setup, invoicing.

## Anti-goals (failure even if it works)

- Current hub users see any change when they keep the default (Hub).
- A Customer-booked parcel can reach a vendor manifest or DRS without being scanned in.
- Old shipments change behaviour (all existing rows are Hub).

## How it works (decided)

### Data
- `shipments.booked_at` VARCHAR(10) NOT NULL DEFAULT 'HUB', values `HUB` | `CUSTOMER`
  (Flyway V211; V210 is taken by activity-log indexes). Exposed as `bookedAt` on create request,
  preview (ignored), list summary and detail responses.
- `manifests.pickup_to_hub` BOOLEAN NOT NULL DEFAULT FALSE, exposed as `pickupToHub`.
- "Awaiting pickup" is not a new status: it is `status = BOOKED and booked_at = 'CUSTOMER'`.
  After receive the status is READY_FOR_MANIFEST, so the flag no longer matters (kept for reports).

### Booking
- Create accepts `bookedAt` (default `HUB` when absent, so old app versions keep working).
- `CUSTOMER` is accepted only when the booking branch is type HUB; otherwise 422
  "Booked at Customer is only for hub bookings."
- Everything else in booking (charges, label, number) unchanged.

### Pickup to my hub manifest
- Manifest create accepts `pickupToHub: true`. Rules:
  - booking branch = delivery branch = a HUB, and the caller must belong to that hub (or be admin);
    this is the one case where "from" may equal "to".
  - every shipment must be BOOKED, booked_at CUSTOMER, booked at that hub, not on another manifest.
  - delivery mode BRANCH_DELIVERY; vehicle, driver optional.
- On attach: status MANIFEST_CREATED, `nextLocationId` = the hub, `deliveryBranchId` left null
  (same as today's hub transfer), history remark "Picked up from customer — manifest <no>".
- Dispatch: **automatic at creation** (status DISPATCHED), skipping the hub out-scan rule and the
  vehicle requirement — the parcels were never inside the hub. (My call; see below.)
- The eligible-shipments list for a pickup manifest returns only that hub's awaiting parcels.

### Blocking everywhere else
- Normal manifest eligibility (`attachToManifest` path, both hub-transfer and branch/vendor) and its
  eligible-list query reject / hide BOOKED + CUSTOMER shipments with
  "Shipment X is still at the customer — receive it at the hub first."
- DRS already accepts only IN_SCAN or READY_FOR_MANIFEST, so awaiting parcels are already excluded.
- `assignOneOutForDelivery` today allows READY_FOR_MANIFEST only when the current location differs
  from the booking branch. A Customer parcel received at its own booking hub must be allowed
  (it has genuinely arrived there), so the rule also accepts booked_at CUSTOMER received parcels.
- `detachFromManifest` reverts a parcel at its booking branch to BOOKED. A received Customer
  parcel removed from a later manifest must revert to READY_FOR_MANIFEST, not back to awaiting.

### Receive
- Existing hub in-scan (`scanOneIn`) already accepts DISPATCHED + nextLocation = receiving hub,
  sets currentLocation, and with no delivery branch moves the shipment to READY_FOR_MANIFEST and
  auto-completes the manifest. No receive change expected beyond history wording
  "Received at <hub>".
- Works on web Hub → Manifest Receive and app Quick Scan.
- **Scan only (owner, 2027-01-01):** a pickup manifest's parcels can only be received by scanning
  each package label. The server rejects tick/select-all receives and single-AWB receives that
  would mark packages not scanned; the web receive screen hides tick boxes for pickup manifests;
  the app receive must scan each package. Other manifests unchanged.
- **Not scanned (owner):** a parcel not scanned stays on that pickup manifest as short, exactly like
  today's receive; scanning it later receives it. No release action.

### Website
- Booking screens: a two-button choice "Booked at: Hub | Customer" near the branch field, shown
  only for hub branches, default Hub.
- Hub manifest screen: a new type "Pickup to my hub" next to the existing types; destination
  fixed to own hub; list shows awaiting parcels; create = created and dispatched.
- Shipment list/view: small "At customer" badge while awaiting.

### Mobile app (courier-mobile-app repo)
- Booking: same Hub / Customer choice for hub users, sends `bookedAt`.
- Loading Sheet: new mode "Pickup to my hub" (sends `pickupToHub: true`, destination = own hub).
- Quick Scan receive: no change expected.
- New APK with raised version code.

## Calls I made (owner can change)

1. Default is **Hub**.
2. Choice only shown when booking at a HUB branch.
3. Pickup manifest is **dispatched automatically on creation**, no out-scan and no vehicle needed.
4. Awaiting parcels can still be edited or cancelled like any BOOKED parcel.
   **Owner:** "Booked at" itself can be changed on shipment edit, by anyone who may edit the
   shipment, only while the parcel is BOOKED and on no manifest (web and app edit, if the app has edit).
5. Tracking wording: "Picked up from customer" (manifest) and "Received at <hub>" (scan).
6. "At customer" badge on lists while awaiting.

## Left to the builder

- Exact placement/styling of the choice on each booking screen (follow each screen's existing controls).
- Whether MIS / booking reports show a "Booked at" column (only if trivial).
- Test layout; follow existing ShipmentServiceImpl / ManifestServiceImpl test patterns.

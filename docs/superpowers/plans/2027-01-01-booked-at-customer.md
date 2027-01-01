# Booked at Customer Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Hub bookings can be marked "Booked at Customer"; such parcels must travel on a "Pickup to my hub" manifest and be scanned in at the hub before any outbound manifest or DRS.

**Architecture:** Two shipment columns (`booked_at`, `pickup_received_at`) define "awaiting pickup" = `booked_at = CUSTOMER and pickup_received_at is null`. A manifest flag `pickup_to_hub` marks the hub-to-itself manifest, which attaches awaiting parcels with next stop = the hub (no delivery branch, like a hub transfer) and dispatches itself. The existing hub in-scan then lands them READY_FOR_MANIFEST at the hub and stamps `pickup_received_at`; everything after is today's flow.

**Tech Stack:** Spring Boot 3 / JPA / Flyway / MySQL 8; Angular 20 (signals, standalone); Flutter app (`/Users/softech/software/courier-mobile-app`, separate repo `itshubhamrk-eng/courier-mobile-application`).

**Spec:** `docs/superpowers/specs/2027-01-01-booked-at-customer-design.md`

## Global Constraints

- Flyway file: `V211__booked_at_customer.sql` (V210 is taken). Check no duplicate V before push.
- Values: `booked_at` ∈ `HUB` | `CUSTOMER`, column default `'HUB'`; JSON field `bookedAt`, absent = `HUB` (old app versions keep working).
- `CUSTOMER` only when booking branch type is `HUB`; else 422 message exactly: `Booked at Customer is only for hub bookings.`
- Normal manifest rejection message exactly: `Shipment %s is still at the customer — receive it at the hub first.`
- Manifest JSON field `pickupToHub` (boolean, default false).
- History remarks exactly: `Picked up from customer — manifest <manifestNumber>` (attach) and `Received at <hub name>` (pickup receive).
- UI copy: choice label `Booked at`, options `Hub` / `Customer`, default `Hub`; manifest type `Pickup to my hub`; badge `At customer`.
- Scan only: pickup-manifest parcels are received only by package scans; web hides tick boxes for pickup manifests; server rejects the no-package-scan in-scan path for awaiting parcels with message `Scan every package label of %s — pickup parcels cannot be ticked.`
- Unscanned pickup parcels stay DISPATCHED on that manifest as short (today's behaviour); no release action.
- `Booked at` editable only while status BOOKED and `manifestId` null, by anyone who may edit the shipment.
- Bulk Booking (Excel) always HUB. CP/branch bookings unchanged.
- Commits: `git -c user.name="Softech" -c user.email="softech@Mac.lan" commit`, message ends `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`. Changelog entry newest-first in `MEMORY/CHANGELOG.md`.
- Tests: backend `cd backend && mvn -q test -Djava.awt.headless=true [-Dtest=X]`; frontend `cd frontend && npx ng test --watch=false [--include=…]` and `npx ng build` (retry on "Inlining of fonts failed"); app `flutter test` + `flutter analyze` in the app repo.

## Review Focus

1. A Customer parcel reaching an outbound manifest through the app's Loading Sheet eligible list (`unassignedDeliveryBranch=true` query) — must be hidden and rejected. Test in Task 2.
2. A pickup manifest shipment received via the web tick box path or the app's tracking-number-only in-scan — must be refused, not silently received. Test in Task 4.
3. Two hub users: hub A trying to put hub B's awaiting parcels on A's pickup manifest — refused. Test in Task 3.
4. Editing a Customer parcel back to Hub after it is on a pickup manifest — refused. Test in Task 1.
5. A received Customer parcel removed from a later vendor manifest — returns to READY_FOR_MANIFEST, still DRS-eligible at the hub. Test in Task 4.

---

### Task 1: Shipment `bookedAt` — storage, booking, edit, responses

**Files:**
- Create: `backend/src/main/resources/db/migration/V211__booked_at_customer.sql`
- Create: `backend/src/main/java/com/courier/modules/shipment/domain/BookedAt.java`
- Modify: `backend/.../shipment/domain/Shipment.java`, `CreateShipmentCommand`, `UpdateShipmentCommand`, create/update request DTOs + mapper, `ShipmentSummaryResponse`, `ShipmentResponse`, `ShipmentServiceImpl.create` (~L332-410) and `update` (~L712)
- Test: `backend/src/test/java/com/courier/modules/shipment/application/BookedAtCustomerBookingTest.java`

**Interfaces:**
- Produces: `enum BookedAt { HUB, CUSTOMER }`; `Shipment.getBookedAt()`, `Shipment.getPickupReceivedAt()`, `Shipment.isAwaitingPickup()` (= CUSTOMER && pickupReceivedAt == null), `Shipment.markPickupReceived(Instant)`; JSON `bookedAt` on create/update request and both responses, `pickupReceivedAt` on responses.

- [ ] **Step 1: Migration** — `ALTER TABLE shipments ADD COLUMN booked_at VARCHAR(10) NOT NULL DEFAULT 'HUB', ADD COLUMN pickup_received_at TIMESTAMP(6) NULL; ALTER TABLE manifests ADD COLUMN pickup_to_hub BOOLEAN NOT NULL DEFAULT FALSE;` plus index `idx_shipments_awaiting_pickup (company_id, booking_branch_id, booked_at, status)`. Dry-run on local MySQL :3420 inside a transaction where possible.
- [ ] **Step 2: Failing tests** in `BookedAtCustomerBookingTest` (follow `ZoneRateServiceRateNotSetTest` Mockito style or the nearest existing ShipmentServiceImpl create test):
  - `createAtHubBranchWithCustomer_savesCustomerAndAwaiting` → saved `bookedAt == CUSTOMER`, `isAwaitingPickup() == true`, status BOOKED.
  - `createWithoutBookedAt_defaultsHub` → `bookedAt == HUB`, `isAwaitingPickup() == false`.
  - `createAtCpWithCustomer_rejected` → `BusinessRuleException` message `Booked at Customer is only for hub bookings.`
  - `updateBookedAt_whileBookedNoManifest_changes`; `updateBookedAt_onManifest_rejected` (message `Booked at can only change while the shipment is booked and on no manifest.`).
- [ ] **Step 3: Run** `mvn -q test -Dtest=BookedAtCustomerBookingTest` → FAIL (symbols missing).
- [ ] **Step 4: Implement** fields (`@Enumerated(STRING)`, `@Builder.Default HUB`), create reads `command.bookedAt()` (null → HUB) and checks booking branch type via the already-loaded `q.bookingBranch()`; update applies the rule only when the requested value differs.
- [ ] **Step 5: Run** the test class → PASS; then `-Dtest='Shipment*Test'` → PASS.
- [ ] **Step 6: Commit** `feat(shipment): Booked at Hub/Customer on booking (V211)`.

### Task 2: Block awaiting parcels from normal manifests; list filter

**Files:**
- Modify: `ShipmentServiceImpl.attachToManifest` (~L1999-2060), `ShipmentCriteria`, `ShipmentSpecifications`, shipment list controller param binding
- Test: `backend/.../shipment/application/AwaitingPickupManifestBlockTest.java`

**Interfaces:**
- Consumes: `Shipment.isAwaitingPickup()` (Task 1).
- Produces: `ShipmentCriteria.awaitingPickup` (`Boolean`; `true` = only awaiting, `false` = exclude awaiting); query param `awaitingPickup`.

- [ ] **Step 1: Failing tests:** `attach_awaitingParcel_hubTransfer_rejected` and `attach_awaitingParcel_branch_rejected` (message per Global Constraints with shipment number); `attach_customerParcelReceived_allowed` (pickupReceivedAt set, status READY_FOR_MANIFEST); `search_awaitingPickupFalse_excludesAwaiting`, `search_awaitingPickupTrue_onlyAwaiting` (specification test in the style of existing ShipmentSpecifications tests).
- [ ] **Step 2: Run** → FAIL.
- [ ] **Step 3: Implement** the check at the top of `attachToManifest` (after status check); spec predicate: awaiting = `bookedAt = CUSTOMER and pickupReceivedAt is null`. Default (null criterion) = no filter, so existing callers are unchanged; the web hub stock query and app eligible query pass `awaitingPickup=false` (Tasks 6, 7).
- [ ] **Step 4: Run** → PASS.
- [ ] **Step 5: Commit** `feat(shipment): customer-booked parcels wait for hub receive before manifest`.

### Task 3: Pickup to my hub manifest (create + automatic dispatch)

**Files:**
- Modify: `manifest/domain/Manifest.java` (field `pickupToHub`), `CreateManifestCommand` (+ `boolean pickupToHub` last), create request DTO + `ManifestMapper` (L30), manifest response DTO, `ManifestServiceImpl.create` (L143-255), `ShipmentService` + `ShipmentServiceImpl`
- Test: `backend/.../manifest/application/PickupToHubManifestTest.java` (style of `ManifestServiceImplTest`); update every `new CreateManifestCommand(` call (ManifestMapper, ManifestServiceImplTest).

**Interfaces:**
- Produces: `Shipment ShipmentService.attachToPickupManifest(UUID shipmentId, UUID manifestId, UUID hubId)` — requires `isAwaitingPickup()`, status BOOKED, `bookingBranchId == hubId`, `manifestId == null`; sets manifestId, `nextLocationId = hubId`, `routedByManifestId`, leaves deliveryBranchId null, status MANIFEST_CREATED, history `Picked up from customer — manifest <no>`.
- Produces: manifest JSON `pickupToHub`.

- [ ] **Step 1: Failing tests:**
  - `create_pickupToHub_sameHubBothEnds_createdAndDispatched` → manifest status DISPATCHED, `pickupToHub true`, `shipmentService.transitionToDispatched` called with the ids; no out-scan check, no vehicle required.
  - `create_pickupToHub_branchNotHub_rejected` (`Pickup to my hub needs a hub.`); `create_pickupToHub_differentEnds_rejected` (`A pickup manifest goes from a hub to the same hub.`).
  - `create_pickupToHub_callerOfOtherHub_rejected` (caller's branch ≠ hub and caller not COMPANY_ADMIN → `You can only make a pickup manifest for your own hub.`).
  - `attachToPickupManifest_notAwaiting_rejected`, `attachToPickupManifest_otherHubsParcel_rejected` (ShipmentServiceImpl side).
  - `create_normal_sameBranchBothEnds_stillRejected` (existing message unchanged).
- [ ] **Step 2: Run** → FAIL.
- [ ] **Step 3: Implement:** in `create`, branch early when `pickupToHub`: validate, force `BRANCH_DELIVERY`, skip the "different branch" and hub-transfer checks, build manifest with `pickupToHub(true)`, attach via `attachToPickupManifest`, then dispatch through a private `dispatchPickup(Manifest)` that reuses the dispatch body minus the hub out-scan check and vehicle/driver requirement (add `Manifest.dispatchPickup(Instant)` if `Manifest.dispatch` insists on a vehicle). Ruling point: wallet/commission side effects of `transitionToDispatched` must be zero for pickup legs — assert in test if any branch-wallet call exists.
- [ ] **Step 4: Run** → PASS; `-Dtest='Manifest*Test'` → PASS.
- [ ] **Step 5: Commit** `feat(manifest): Pickup to my hub manifest, dispatched on creation`.

### Task 4: Receive, scan-only, DRS and remove rules

**Files:**
- Modify: `ShipmentServiceImpl.scanOneIn` (~L2359-2440), `inScan` tick-free overload (~L2245), `assignOneOutForDelivery` (~L2553), `detachFromManifest` (~L2068)
- Test: `backend/.../shipment/application/PickupReceiveTest.java`

**Interfaces:** Consumes `isAwaitingPickup()`, `markPickupReceived(Instant)` (Task 1); pickup leg attached as in Task 3.

- [ ] **Step 1: Failing tests:**
  - `scan_pickupParcel_allPackagesScanned_readyForManifestAtHub` → status READY_FOR_MANIFEST, currentLocation = hub, `pickupReceivedAt` set, history `Received at <hub name>`.
  - `inScan_withoutPackageScans_pickupParcel_refused` → outcome not ok, message per Global Constraints; shipment stays DISPATCHED.
  - `inScan_packagesShort_pickupParcel_staysDispatchedAndShort` (existing tally behaviour holds).
  - `drs_receivedCustomerParcelAtOwnBookingHub_allowed`; `drs_awaitingParcel_refused` (status BOOKED → existing refusal).
  - `detach_receivedCustomerParcel_revertsToReadyForManifest`; `detach_hubBookedParcel_stillRevertsToBooked`.
- [ ] **Step 2: Run** → FAIL.
- [ ] **Step 3: Implement:** scanOneIn stamps `markPickupReceived(now)` when `isAwaitingPickup()` before status change; tick-free overload returns the refusal outcome for awaiting parcels (package-scan overload untouched); `atHubUnassigned` also true when `bookedAt == CUSTOMER && pickupReceivedAt != null`; detach reverts to READY_FOR_MANIFEST when `bookedAt == CUSTOMER && pickupReceivedAt != null`.
- [ ] **Step 4: Run** → PASS; full backend suite → all green (record count).
- [ ] **Step 5: Commit** `feat(shipment): receive pickup parcels by scan only; DRS and removal rules`.

### Task 5: Website booking choice, edit, badge

**Files:**
- Modify: `frontend/src/app/features/shipment/shipment-create.ts` (shared by Consignment Booking), `quick-booking.ts`, Shipment model (`core/models/shipment.model.ts` or wherever `rateNotSet` lives), `components/shipment-table.ts`, `shipment-view.ts`
- Test: `features/shipment/booked-at.spec.ts`

**Interfaces:** Consumes JSON `bookedAt`, `pickupReceivedAt` (Task 1). Produces helper `isAwaitingPickup(s: Shipment): boolean` in `core/utils/booked-at.util.ts`.

- [ ] **Step 1: Failing specs:** choice hidden when selected booking branch type ≠ HUB; shown with default `Hub` for a hub branch; create body carries `bookedAt: 'CUSTOMER'` when picked; quick-booking same; `isAwaitingPickup` true only for CUSTOMER without `pickupReceivedAt`; table renders `At customer` badge for awaiting rows; edit form disables the choice unless status BOOKED and no manifestId.
- [ ] **Step 2: Run** `npx ng test --watch=false --include=src/app/features/shipment/booked-at.spec.ts` → FAIL.
- [ ] **Step 3: Implement** with each screen's existing segmented/toggle control; form control `bookedAt` default `'HUB'`; badge styled like the Rate Not Setup badge.
- [ ] **Step 4: Run** spec → PASS; `npx ng build` → success.
- [ ] **Step 5: Commit** `feat(web): Booked at Hub/Customer on booking, At customer badge`.

### Task 6: Website pickup manifest and scan-only receive

**Files:**
- Modify: `features/hub-operations/hub-manifest.ts` (stock query L329-332, create L425-431), manifest model (+`pickupToHub`), `features/shipment-movement/in-scan.ts` (tick boxes L106-112, `toggleShipment`/`toggleAll`)
- Test: `features/hub-operations/hub-manifest.spec.ts`, `features/shipment-movement/in-scan-pickup.spec.ts`

- [ ] **Step 1: Failing specs:** hub manifest normal stock query sends `awaitingPickup: false`; choosing `Pickup to my hub` fixes destination to own hub, loads with `awaitingPickup: true, status: BOOKED, bookingBranchId: hub`, creates with `pickupToHub: true, deliveryBranchId: hub, hubTransfer: false`, success toast `Pickup manifest <no> created and dispatched. Receive it at Manifest Receive.`; in-scan for a manifest with `pickupToHub` renders no checkboxes and `toggleShipment`/`toggleAll` do nothing, subtitle `Scan the barcode on each package label.`
- [ ] **Step 2: Run** → FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** specs → PASS; all frontend tests → green; `npx ng build` → success.
- [ ] **Step 5: Commit** `feat(web): Pickup to my hub manifest; scan-only receive`.

### Task 7: Mobile app

**Files (app repo, own branch `feat/booked-at-customer` from its main):**
- Modify: `lib/features/booking/presentation/booking_page.dart` (SegmentedButton pattern ~L479), `booking/data/booking_repository.dart` (create body ~L185-201), shipment model for `bookedAt`/`pickupReceivedAt`, `loading_sheet/data/loading_sheet_repository.dart` (`LoadingMode` + `pickup`, eligible ~L113-124, create ~L133-147), `new_loading_sheet_page.dart`, `drs/data/drs_repository.dart` `inScan` (~L256) + `quick_scan/presentation/quick_scan_page.dart`, `pubspec.yaml` version
- Test: matching `test/` files

- [ ] **Step 1: Failing tests:** booking body has `bookedAt` (`HUB` default, `CUSTOMER` when chosen, choice shown only when branch type HUB); Loading Sheet `pickup` mode: eligible query `awaitingPickup=true&status=BOOKED&bookingBranchId=<hub>`, create body `pickupToHub: true, deliveryBranchId == bookingBranchId`; other modes send `awaitingPickup=false`; in-scan of a pickup manifest sends `scannedPackages` (one `<AWB>-NNN` per label, via existing `PackageTally`) and refuses to finish by shipment tick; if the app has a shipment edit screen, `Booked at` is editable there under the same rule as web.
- [ ] **Step 2: Run** `flutter test` → FAIL.
- [ ] **Step 3: Implement**; raise version code (current last APK 1.0.5+6 per memory — use next free).
- [ ] **Step 4: Run** `flutter test` and `flutter analyze` → clean.
- [ ] **Step 5: Commit** in the app repo `feat: Booked at Customer, pickup loading sheet, scan-only receive`.

### Task 8: Changelog and whole-branch check

- [ ] **Step 1:** `MEMORY/CHANGELOG.md` entry `## 2027-01-01 — Booked at Customer` (what, V211, app version).
- [ ] **Step 2:** backend full suite, frontend full tests + build → green; record counts.
- [ ] **Step 3:** Commit `docs: changelog for Booked at Customer`.

## Addendum (user, 2027-01-01)

Vehicle details on a pickup manifest are optional: web (Task 6) and app (Task 7) show vehicle, driver name and driver mobile as optional fields; server (Task 3) saves them when given (vehicle must be an active vehicle if given) and requires none.

Pickup manifest "From" is the customer name, not the hub: V211 adds `manifests.pickup_from_name VARCHAR(500) NULL`; Task 3 fills it on create with the distinct customer names of its shipments (business customer display name, else sender name), joined ", ", max 500 chars, JSON `pickupFromName`; Tasks 6 and 7 show it as From (lists, receive header, manifest print) for pickup manifests.

# E-Way Bill Management

**Status:** DONE (v0.30.0, 2026-08-20). New package `com.courier.modules.ewaybill`,
migration `V47`. Integrated into Shipment Booking (`com.courier.modules.shipment`), not a
standalone unrelated module — see "Integration point" below for why.

## Purpose

Business rule the whole module exists for: a shipment whose **invoice value exceeds the
company's own configurable threshold** (`CompanySettings.ewayBillMandatoryValue`, default
`50000.00`) may not have its AWB generated until it carries a `VALIDATED` E-Way Bill. At or
under the threshold, an E-Way Bill is optional — a shipment may still carry one (any
status), or none at all. The threshold is never hardcoded in application code; it is read
fresh from Company Settings on every check, so a company can tune it without a deploy.

## Shape

```
EwayBill (own table, CompanyOwnedEntity, own lifecycle — not a Shipment sub-table)
├── shipmentId          real FK to shipments(id), ON DELETE RESTRICT
├── ewayBillNumber       nullable until issued; UNIQUE(company_id, eway_bill_number)
├── invoiceNumber, invoiceDate, invoiceValue     required
├── documentType         INVOICE | BILL_OF_SUPPLY | DELIVERY_CHALLAN | OTHERS
├── documentNumber, documentDate
├── transporterId        free text — no Transporter/Vendor entity exists yet in this
│                        codebase (VENDOR permission module is seeded, nothing implements
│                        it — the same "responsibility list ahead of the code" pattern)
├── vehicleNumber, distance
├── validFrom, validUntil
├── status               NOT_REQUIRED | REQUIRED | PENDING | UPLOADED | VALIDATED |
│                        INVALID | EXPIRED | CANCELLED — EwayBillStatus.canTransitionTo
│                        is the one source of truth; CANCELLED is terminal
├── documentUrl          no new file-storage backend — reuses shipment's own
│                        FileStoragePort/S3 seam (keyPrefix "eway-bill"), not duplicated
└── remarks

shipments (V47 additions, not a new table)
├── invoiceValue         entered at booking time — the number the mandatory check reads
└── ewayBillRequired     frozen at booking time from invoiceValue vs. the threshold in
                         effect that moment — never recomputed against a later threshold
                         change, so an already-booked shipment's requirement never drifts

company_settings_config (V47 addition)
└── ewayBillMandatoryValue   DECIMAL(19,4) DEFAULT 50000.0000 — new "E-Way Bill" section,
                             `PATCH /company-settings/eway-bill`, same merge-not-blank
                             pattern every other section already follows
```

No unique `(company_id, shipment_id)` — a shipment may carry more than one row over its
life (a `CANCELLED` one re-issued). `EwayBillServiceImpl.currentFor` (reads) takes the
newest non-cancelled row, falling back to the newest row overall if every one is
cancelled; `upsertForShipment` (writes) never reuses a cancelled row — a write past
cancellation always issues a fresh one. **A real bug this asymmetry caught in its own
unit test** (`upsertReissuesAfterCancellation`): the first draft used the read helper's
own cancelled-fallback for writes too, which tried to resurrect a `CANCELLED` row straight
to `VALIDATED` and threw `EwayBillStatus`'s own illegal-transition guard. Fixed by giving
`upsertForShipment` its own non-cancelled-only lookup.

## Integration point — why this lives inside Shipment Booking's own transaction

The brief's flow diagram places "Check E-Way Bill Requirement" and "Validate E-Way Bill"
**before** Pricing and AWB Generation, inside the same booking flow — but this codebase
mints the AWB synchronously inside `ShipmentServiceImpl.create()`, a single
`@Transactional` method, not a separate later step. There is no "AWB Generation" action to
intercept after the fact.

So the gate is enforced **inline, inside `create()`/`update()`**, before anything is
persisted:

1. `CreateShipmentCommand`/`UpdateShipmentCommand` gained `invoiceValue` and an optional
   `EwayBillDataCommand ewayBill` (reused across three call sites — standalone create/
   update and this inline booking path — see `EwayBillDataCommand`'s own doc).
2. `EwayBillService.isRequired(invoiceValue)` — `invoiceValue > mandatoryThreshold()`.
3. `EwayBillService.enforceBookingRequirement(invoiceValue, ewayBill)` — no-op if not
   required; otherwise throws `BusinessRuleException` with **exactly** the brief's own
   wording (`"E-Way Bill is mandatory because invoice value exceeds ₹50,000."`, threshold
   interpolated) if `ewayBill` is missing, or the provider's own reason appended if present
   but invalid. Thrown **before** the shipment is built or an AWB number is minted — the
   whole transaction never starts writing, so "do not generate AWB" is a real backend
   guarantee, not a frontend-trusted checkbox.
4. Only after the shipment is saved (has an id) does `EwayBillService.upsertForShipment`
   create/update the `EwayBill` row — `VALIDATED` if the provider accepted it, `INVALID`
   otherwise (recorded, not blocking, when the E-Way Bill was optional in the first place).

`update()` (`PUT /shipments/{id}`, full replacement while still `BOOKED`) runs the exact
same two-step gate — an edit that raises `invoiceValue` past the threshold must not leave
the shipment `BOOKED` without a validated E-Way Bill either, even though no new AWB is
minted on update.

**Standalone lifecycle** (`POST/PUT/GET /eway-bills`, `.../validate`, `.../upload`,
`.../cancel`) exists alongside the inline path for managing an E-Way Bill *after*
booking — amending vehicle/validity, re-validating, attaching the document, cancelling and
re-issuing. `EwayBillController`'s own class doc is explicit that the booking-time gate is
enforced in `ShipmentController`, not here.

## GST data (Phase 1, 2026-12-19)

- Invoices live in `shipment_invoices` (V184). Items carry HSN, UQC unit, taxable value and
  rates (V185), and may point at one invoice. The shipment carries party GSTIN, trade name,
  place and state code (V186).
- Part-A copies the lines into `eway_bill_items` (V188) and the totals onto `eway_bill` (V187),
  so a later edit of the shipment does not change a bill already made.
- GSTIN rule (`com.courier.shared.gst.Gstin`): shape plus mod-36 check character. `URP` or blank
  means unregistered and is stored as null. The placeholder `27AAAAA0000A1Z5` fails the check.
- HSN is needed on every item only when an E-Way Bill is required and no E-Way Bill number was
  typed.
- Per-GSTIN GSP accounts: `company_ewaybill_config` (V189), `/api/v1/company-ewaybill-config`.
  Read by `EwayBillProviderResolver`.
- Still open:
  - one E-Way Bill per invoice (bookings with several invoices are left to a person);
  - decimal quantity;
  - dispatch-from / ship-to addresses.

## GSP calls (Phase 2, 2026-12-19)

- **Who calls.** Booking and dispatch never call the provider. They prepare the bill, and
  `EwayBillCallScheduler` hands the call to `EwayBillGspWorker` after commit, on the
  `ewayBillExecutor`. Retry and cancel are a person waiting for the answer, so they call the
  worker directly.
- **Which provider.** `EwayBillProviderResolver`: account by consignor GSTIN, then consignee
  GSTIN, then the only enabled account, else the deployment's provider. A new GSP is a new
  `EwayBillProviderFactory` bean.
- **Worker steps.** Claim (own transaction: request id, `IN_FLIGHT`), call (no transaction),
  `eway_bill_events` row (own transaction), outcome onto the bill. `UNKNOWN` = timed out after
  sending; the next Part-A looks the document up first (`EwayBillProvider.findByDocument`; the
  default "unsupported" means raise it again).
- **Part-B per leg.** `part_b_count` counts the legs sent. A new vehicle on a GENERATED bill
  sends Part-B again.
- **Typed numbers.** A number typed at booking, on an edit or through the API is kept and the bill
  is GENERATED at once, with no provider call. With no GSP at all, dispatch leaves such a bill alone.
- **Still open:**
  - The real GSP adapter and its field and code mapping, including the cancel reason codes
    and the Part-B "from place / state / reason" fields, which are not sent yet.
  - Pending bills, retries and expiry: done, see the next section.

## Automatic Part-A and Part-B (Phase 3, 2026-12-21)

Design `docs/superpowers/specs/2026-12-21-automatic-eway-bill-design.md`, plan beside it in
`plans/`. `V194` (columns, `eway_bill_consignors`) and `V195` (monitor menu row, copied to every
role that holds Short Shipments).

- **Who gets an automatic bill.** `EwayBillAutomationGate`, at booking and again when sending: one
  invoice only, consignor listed as authorised (Settings > Customers for automatic E-Way Bills),
  not a tax invoice of an e-invoice customer, preflight clean. Otherwise the desk types the number.
- **Dispatch before Part-A.** `part_b_wanted` remembers the vehicle; it is sent once there is a
  number.
- **Retries.** Only `next_retry_at` starts one: 5, 15, 60 minutes, then every 3 hours, for 24
  hours (`RetrySchedule`, `EwayBillRecoveryJob` every 5 minutes). Only "portal unavailable" and
  "no answer" are retried; a refusal waits for a person. An unanswered Part-A is looked up by
  document before anything is sent again; if the GSP cannot look it up, a person must check the
  portal (`retry?checkedOnPortal=true`).
- **Bills left pending before V194** have no `next_retry_at`: use Retry.
- **Blocked account.** A refused login sets `blocked_at`; no calls until the account is saved or
  a connection test passes, which also resumes the bills it stopped. A refusal of a login that was
  changed while the call ran blocks nothing; that bill is tried again.
- **No account switched on.** A retry that comes due then becomes `FAILED` ("No GSP account is switched
  on") and waits under Needs correction. Switching an account on makes those bills due again, except
  for shipments delivered, returned or cancelled.
- **Dispatch and a server stop.** `eway_bill_dispatches` (`V196`) keeps the vehicle in the dispatch's
  own transaction until it is on the bills. The recovery job finishes rows left over; after a day it
  gives up and logs an error.
- **Dispatch after the validity ended.** The vehicle is stored, not sent: the bill becomes `FAILED` and
  says to extend and retry. An `EXPIRED` bill passes the vehicle to the bill made after it.
- **Validity.** `EwayBillExpiryJob` hourly; extend within 8 hours either side of the end; cancel on
  the portal within 24 hours and only for bills raised here (typed numbers are only detached).
- **Sandbox** accounts need `EWAYBILL_ALLOW_SANDBOX=true`; their bills show `TEST` and never count as
  valid.
- **Dispatch never stops.** Manifest Finalization and Hub Dispatch ask first when a shipment has no
  valid bill (`GET /manifests/{id}/eway-bill-warnings`).
- **Screens.** Reports > E-Way Bill Monitor; Correct / Extend / Retry there and on Shipment Details
  (`EwayBillActionsService` holds the shared flows); Settings cards for customers and accounts.
- **Shipment edited.** The Edit page has no E-Way Bill fields. `refreshForShipment` puts what changed
  (sender, receiver, goods) on a bill without a number and sends it again; a value lowered below the
  limit cancels it. The edit is refused while a call runs or has no answer, because a bill with the
  old data may exist. A bill with a number is never changed by an edit.
- **Settled by a person.** `POST /{id}/number` puts a portal-made number on a bill without one;
  `POST /{id}/vehicle-on-portal` returns a failed Part-B to GENERATED. Both booking pages also take a
  number. A typed number must be 12 or 14 digits (spaces are dropped). A number already on another shipment's bill is refused, also when a lookup returns it.
- **Cancel without an answer.** A bill without a number is looked up first; an unanswered cancel reads
  the government status before the next one.
- **Failed Part-B with a number** can still be extended, shows under Expiring and expires.
- **Recovery** runs on `ewayBillExecutor`, at most 50 calls a run, and leaves a company alone for the
  rest of the run once its GSP does not answer.
- **Remaining:** the chosen GSP's transport and factory (needs its API document), sandbox tests, a
  one-customer pilot, one bill per invoice.

## EwayBillProvider — the "future ready" seam

`EwayBillProvider.validate(ValidationRequest) -> ValidationOutcome` is the seam between
"confirm an E-Way Bill's data is good" and whichever authority actually confirms one.
Today's only implementation, `LocalEwayBillProvider`, does **local field/format checks
only** — 12-digit number shape, non-blank invoice number/date, positive invoice value,
validity not already expired — never a call to the government e-way bill portal, per the
brief's own "do not implement an external API unless already configured." A real
government/GST-network integration becomes a second `EwayBillProvider` implementation
swapped in by configuration, with zero change to `EwayBillServiceImpl` or Shipment
Booking. Auto-generate/auto-extend/cancel/expiry-alerts/vehicle-update/transporter-update
are all reachable through this same seam once a real provider exists — none were built
here, since none are configured in this deployment (the brief's own instruction).

## Permissions

`PermissionModule.EWAY_BILL` (135, between `SHIPMENT` 130 and `TRACKING` 140), 8 rights:
`CREATE`/`READ`/`UPDATE`/`SEARCH`/`EXPORT`/`UPLOAD`/`VALIDATE`/`CANCEL`. Two new
`PermissionAction` values, `VALIDATE`(23)/`CANCEL`(24) — the brief's own `EWAY_BILL_VIEW`
is seeded as `EWAY_BILL_READ`: this catalogue has never used a `_VIEW` code anywhere
(`SHIPMENT_READ`, `CUSTOMER_READ`, …), so `EWAY_BILL` follows the existing vocabulary
rather than being the one exception. Catalogue 223 → 231 (`DefaultPermissionCatalogTest`
asserts it). `BRANCH_MANAGER`/`BOOKING_OPERATOR` (the two roles that already hold
`SHIPMENT_CREATE`) are extended with all eight, same precedent V16/V17 set.

RBAC enforcement itself is still role-based (`WRITERS = hasAnyRole(COMPANY_ADMIN,
BRANCH_MANAGER, OPERATOR)`, `READERS = isAuthenticated()`), matching every other module
ahead of the "authorise on permissions" capstone — the seeded catalogue rows are the
"responsibility list ahead of the code" this project has flagged before, not yet wired
into `@PreAuthorize`.

## API

| Method | Path | Notes |
|---|---|---|
| `POST` | `/api/v1/eway-bills` | Attach an E-Way Bill to an already-booked shipment |
| `PUT` | `/api/v1/eway-bills/{id}` | Full replacement; refused once `CANCELLED` |
| `GET` | `/api/v1/eway-bills/{id}` | |
| `GET` | `/api/v1/eway-bills` | Paged, filterable by `shipmentId`/`status` |
| `POST` | `/api/v1/eway-bills/{id}/validate` | Re-runs `EwayBillProvider` against current fields |
| `POST` | `/api/v1/eway-bills/{id}/upload` | multipart `file`, PDF/JPG/PNG only |
| `POST` | `/api/v1/eway-bills/{id}/cancel` | Terminal |
| `POST` | `/api/v1/eway-bills/{id}/retry` | `checkedOnPortal=true` after a person looked |
| `GET` / `PUT` | `/api/v1/eway-bills/{id}/detail`, `/part-a` | Read / correct a refused bill and send it again |
| `POST` | `/api/v1/eway-bills/{id}/extend` | Longer validity |
| `GET` | `/api/v1/eway-bills/monitor`, `/monitor/counts` | Bills that need a person |
| `GET` / `POST` / `PUT` | `/api/v1/eway-bill-consignors` | `COMPANY_ADMIN` only |
| `POST` | `/api/v1/company-ewaybill-config/{id}/test` | Logs in, makes no bill |
| `PATCH` | `/api/v1/company-settings/eway-bill` | The mandatory threshold, `COMPANY_ADMIN` only |

`ShipmentResponse` gained `invoiceValue`, `ewayBillRequired`, and a nested `ewayBill`
(`EwayBillInfo`: id/number/status/invoiceValue/validFrom/validUntil/documentUrl) — plain
fields only, no enum type, so `shipment.api` depends only on `ewaybill.application`
(`EwayBillService.EwayBillSnapshot`), never on `ewaybill.domain` — the architecture doc's
"a feature may depend on another feature's application service, never its domain
entities" rule, applied here even though a couple of older cross-module reads elsewhere in
this codebase (e.g. `ShipmentServiceImpl.resolveRouteCode` returning a `Route` domain
entity) don't hold themselves to it as strictly.

## Frontend (`features/shipment`)

**Booking screen** (`shipment-create.ts`): a new "E-Way Bill" card — Invoice Value input,
a live `E-Way Bill Optional` / `⚠ E-Way Bill Mandatory` chip (auto-opens the section the
moment the value crosses the threshold, read from `GET /company-settings`'s new `ewayBill`
section, default 50000 until that resolves), "+ Add E-Way Bill" reveals E-Way Bill Number/
Invoice Number/Invoice Date/Vehicle Number/Valid From/Valid Until/Remarks plus a document
picker, "Remove" clears it back to unset. `ewayBillReason()` (a plain method, not
`computed()` — same `FormControl.value` staleness reason as this file's existing
`readyToPrice()`) mirrors `LocalEwayBillProvider`'s own checks for instant feedback and
disables **Book Shipment** with the reason shown next to it — **UX only**, the backend
re-enforces the real gate regardless; the frontend cannot be trusted to have gotten this
right, per the brief's own instruction.

**Booking Summary sidebar** (this app's actual "Review & Confirm" surface — the booking
screen is one page with a sticky pricing sidebar, not a step wizard; see
`shipment-booking.md`) shows Invoice Value and the same Optional/Mandatory line next to
Route/Load, and repeats the blocking reason directly above the Book button.

**Document upload**: picked as a `File` at booking time (matching the existing "Shipment
Image" delayed-upload shape), actually uploaded via `POST /eway-bills/{id}/upload` **after**
`book()` succeeds — the response's own `ewayBill.id` (nested on `ShipmentResponse`) is what
makes this possible without a second round trip. Fire-and-forget: a failed document upload
never undoes an already-booked, already-validated shipment.

**Shipment Details** (`shipment-view.ts`): new "E-Way Bill" card — Required/Invoice Value/
Number/Status/Validity/Document link, shown whenever the shipment has any of
`ewayBillRequired`/`invoiceValue`/`ewayBill` set; a red "Missing — required before AWB
generation" line when required but absent (should not normally be reachable, since the
backend blocks that shipment from ever having been booked — shown anyway as a defensive
display, e.g. for data from before this module existed). `Validate`/`Upload Document`/
`Cancel` actions call the standalone `EwayBillService` (new `features/shipment/eway-bill
.service.ts`, mirrors `ShipmentService`'s own shape one-to-one) and reload the shipment on
success.

**List page**: Reports > E-Way Bill Monitor (2026-12-21), see Phase 3 above.

## Testing

Backend: `EwayBillStatusTest` (every legal/illegal transition, including the terminal
`CANCELLED` and the self-transition refusal `upsertForShipment`'s status-diffing depends
on), `EwayBillServiceImplTest` (20 cases — `isRequired` at/under/over the threshold,
`enforceBookingRequirement` optional-allows-nothing / mandatory-missing-refused-with-exact-
wording / mandatory-invalid-refused / mandatory-valid-passes, `upsertForShipment`
create-when-none / update-existing-in-place / **reissue-after-cancellation** / marks-
INVALID-without-throwing, `create`'s DB-constraint-violation translation, `cancel`/
`validate` both refusing an already-`CANCELLED` row). `mvn test` 791 → 813 (backend was
mid-flight with an unrelated, concurrently-developed "manual shipment number" feature
landing in this same working tree during this task — both features' test suites coexist
cleanly; see the concurrent-session note below). `DefaultPermissionCatalogTest` updated
223 → 231.

Frontend: `tsc --noEmit -p tsconfig.app.json` and `ng build --configuration production`
both clean; `ng test` 133/134 (the one failure, `navigation.config.spec.ts`'s "reads the
branch and shipment reports" case expecting a `reports-dashboard` nav node, is pre-existing
and unrelated — confirmed via `git log`/`git diff` that this task never touched
`navigation.config.ts`, and the failure predates this session).

**Not verified live** — no MySQL boot or browser click-through this session; verification
stopped at the compile/build/unit-test bar, same precedent several other modules in this
project have shipped under (e.g. Follow-up 0.29.0, GST-on-Freight-Factor 0.24.0). `V47` has
not been applied against a real database.

## Concurrent session note (2026-08-20)

This task's own working tree had a second, concurrent session actively building an
unrelated "manual shipment number" feature (`CreateShipmentRequest.manualShipmentNumber`,
`ShipmentServiceImpl.existsByCompanyIdAndShipmentNumber`, `ShipmentService
.attachPodAsset`) in the exact same files this module needed to touch
(`ShipmentServiceImpl`, `ShipmentService`, `CreateShipmentCommand`, `ShipmentMapper`,
`CreateShipmentRequest`, `ShipmentServiceImplTest`) — several `mvn test` runs mid-task
briefly failed on the other session's own not-yet-finished edits (a referenced method not
yet added), self-resolved a short wait later each time, matching the same pattern
`[[branch-wallet]]`/`shipment-movement.md`'s own 0.28.5/0.28.6 notes describe. Both
features' code and tests coexist cleanly in the final state; worth remembering that this
working tree had two sessions in it again, not one, for whoever reads the diff next.

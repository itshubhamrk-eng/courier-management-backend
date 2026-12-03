# Copy Customer Pricing Setup Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Let a company admin copy one TBB customer's whole pricing setup (zones, their districts/cities, rate cards) to another TBB customer in one atomic action.

**Architecture:** New `PricingZoneCopyService` in `modules/customerpricing/application` that composes the existing `PricingZoneService` and `ZoneRateService` (so every existing validation and audit record still runs) inside one `@Transactional` method, after a pre-flight conflict check that reads only through those same services. A new `POST /api/v1/pricing-zones/copy` endpoint exposes it. The Angular Customer Rates screen gets a "Copy rates from…" dialog modelled on `district-freight-copy-dialog.ts`.

**Tech Stack:** Spring Boot 3 / Java 21 / JPA / JUnit 5 + Mockito + AssertJ (backend, `mvn test`); Angular standalone components + Angular Material dialog + Vitest/Karma spec style as in `district-freight-copy-dialog.spec.ts` (frontend, `ng test`).

**Spec:** `docs/superpowers/specs/2026-12-03-copy-customer-rates-design.md`

## Global Constraints

- Both customers must be `CustomerType.BUSINESS`, different from each other, live, in the caller's company. Violations throw `BusinessRuleException` (HTTP 422).
- Zone name is unique per customer, case-insensitive, live rows only. A location may not sit in two zones of one customer; a whole-district entry (`cityId == null`) overlaps any city of that district (`ZoneLocation.overlaps`).
- Conflicts are all-or-nothing: if anything clashes, nothing is written and the 422 message lists every clash.
- Only ACTIVE source zones are copied (as ACTIVE). A source zone without a rate card is copied without one.
- Source fallback zones (`PricingZone.isFallback()`, scopes `REST_OF_STATE` / `OUT_OF_STATE`) are NOT recreated: their rate card is applied to the target's fallback zone of the same scope (create it with `fallbackScope` if missing). Conflict only if that target fallback zone already has a rate card.
- A copied rate keeps `effectiveFrom`/`effectiveTo`; if the source rate is INACTIVE, call `ZoneRateService.deactivate` after saving.
- Source with zero copyable zones → `BusinessRuleException("Customer %s has no active pricing zones to copy.")`.
- Writes: `hasRole('COMPANY_ADMIN') or hasAuthority('PRICING_ZONE_CREATE')`, same as `PricingZoneServiceImpl.create`.
- Response counts: `zonesCreated`, `locationsCreated`, `ratesCopied` (fallback-zone rates count in `ratesCopied`, not `zonesCreated` unless the target fallback zone had to be created).
- Frontend: standalone components, `ChangeDetectionStrategy.OnPush`, `UiButton`/`UiSelect`, errors via `NotificationService.error(e?.error?.message ?? '…')`.

## Review Focus

- Target already has the two auto-provisioned catch-all zones (the common case) → copy must succeed, rates land on them, no duplicate-name error.
- Target catch-all zone already has a rate → refuse, naming "Rest of Maharashtra"/"Out of Maharashtra".
- Source zone name equals a target zone name differing only in case/whitespace → counted as a clash.
- Source whole-district location vs target city-level location in the same district (and the reverse) → clash.
- Source == target, individual (non-BUSINESS) customer on either side, or a customer from another company → 422 / not found, nothing written.
- Source with only inactive zones, or only catch-all zones with no rates → "nothing to copy" vs. successful no-op must be unambiguous (see Task 1 tests).
- A failure mid-copy (e.g. `ZoneRateService.save` throws) leaves the target untouched (transaction rolls back; no partial zones).

---

### Task 1: PricingZoneCopyService (backend core)

**Files:**
- Create: `backend/src/main/java/com/courier/modules/customerpricing/application/PricingZoneCopyService.java`
- Create: `backend/src/main/java/com/courier/modules/customerpricing/application/PricingZoneCopyServiceImpl.java`
- Test: `backend/src/test/java/com/courier/modules/customerpricing/application/PricingZoneCopyServiceImplTest.java`

**Interfaces:**
- Consumes: `PricingZoneService.search(UUID customerId, ZoneStatus status, String search): List<PricingZoneView>`, `PricingZoneService.create(UUID, String, String, FallbackScope, List<LocationInput>): PricingZoneView`, `ZoneRateService.search(UUID customerId): List<ZoneRateView>`, `ZoneRateService.getByZone(UUID): Optional<ZoneRateView>`, `ZoneRateService.save(UUID zoneId, SaveCommand): ZoneRateView`, `ZoneRateService.deactivate(UUID)`, `CustomerService.getById(UUID): Customer`, `AuditService.record(AuditAction, String, UUID, Map)`.
- Produces: `PricingZoneCopyService.copy(UUID sourceCustomerId, UUID targetCustomerId): CopyResult` and `record CopyResult(int zonesCreated, int locationsCreated, int ratesCopied)` (nested in the interface).

- [ ] **Step 1: Write failing tests** in `PricingZoneCopyServiceImplTest` (Mockito, `@ExtendWith(MockitoExtension.class)`, lenient strictness, same shape as `DistrictLevelFreightServiceImplTest`). Mock `PricingZoneService`, `ZoneRateService`, `CustomerService`, `AuditService`. Tests, each asserting on `copy(SOURCE, TARGET)`:
  - `copiesZonesLocationsAndRates`: source has ACTIVE zones "West" (district D1 whole + city C2 of D2) with a rate, "East" without a rate; target has only fallback zones → result `(2, 3, 1)`; `zoneService.create(TARGET, "West", desc, null, [D1/null, D2/C2])` called; `rateService.save(newWestId, command with same charges, window and slabs)` called.
  - `appliesFallbackRateToExistingTargetCatchAll`: source "Rest of Maharashtra" (REST_OF_STATE) with a rate, target has its own REST_OF_STATE zone with no rate → `rateService.save(targetFallbackZoneId, …)` called, `zoneService.create` never called for it, result `(0, 0, 1)`.
  - `createsMissingTargetCatchAll`: target lacks the OUT_OF_STATE zone → `zoneService.create(TARGET, name, desc, FallbackScope.OUT_OF_STATE, List.of())` then rate saved.
  - `refusesWhenTargetCatchAllAlreadyRated`: message contains "Rest of Maharashtra" and nothing created/saved (`verify(zoneService, never()).create(...)`, `verify(rateService, never()).save(...)`).
  - `refusesDuplicateZoneNameIgnoringCaseAndWhitespace`: source " west ", target "West" → `BusinessRuleException`, message contains the zone name.
  - `refusesOverlap`: source whole-district D1 vs target city-level D1/C1 in an existing target zone → exception; and the reverse (source city vs target whole district).
  - `listsEveryClashInOneMessage`: two clashes → both named in the message.
  - `refusesSameCustomer`, `refusesIndividualCustomer` (source and target variants), `refusesEmptySource` (only inactive zones, or none) with message `"Customer %s has no active pricing zones to copy."`.
  - `copiesInactiveRateThenDeactivates`: source rate status INACTIVE → `rateService.deactivate(newZoneId)` called.
  - `recordsAuditOnSuccess`: `auditService.record(AuditAction.PRICING_ZONE_COPIED, "PricingZone", TARGET, Map with sourceCustomerId, targetCustomerId, zonesCreated, locationsCreated, ratesCopied)`.

- [ ] **Step 2: Run to verify failure**

Run: `cd backend && mvn -q -Dtest=PricingZoneCopyServiceImplTest test`
Expected: compilation FAIL (`PricingZoneCopyService` not defined).

- [ ] **Step 3: Add `PRICING_ZONE_COPIED` to `AuditAction`** in `backend/src/main/java/com/courier/shared/audit/domain/AuditAction.java`, next to `PRICING_ZONE_LOCATION_REMOVED` (line ~150), following the file's existing ordering.

- [ ] **Step 4: Implement `PricingZoneCopyService`** (interface with nested `CopyResult`) and `PricingZoneCopyServiceImpl` (`@Service @RequiredArgsConstructor @Slf4j`, `@Transactional` + `@PreAuthorize(WRITE + " or hasAuthority('PRICING_ZONE_CREATE')")` on `copy`, `WRITE = "hasRole('" + Roles.COMPANY_ADMIN + "')"` as in `PricingZoneServiceImpl`). Algorithm: (1) validate customers via `CustomerService.getById` (company-scoped lookup throws not-found for other companies); (2) load source ACTIVE zones and rates, target zones (all statuses) and rates; (3) pre-flight: collect clash strings (non-fallback name clash via `trim().toLowerCase()`; location clash via `ZoneLocation.overlaps` semantics against every target location; fallback clash when the target's same-scope zone already has a rate); throw one `BusinessRuleException` with all clashes joined by "; " if any; (4) write: non-fallback zones via `zoneService.create`, then rates via `rateService.save` mapping `ZoneRate`/`ZoneRateSlab` to `SaveCommand`/`SlabInput` (`expectedVersion` null); fallback zones via save on the target zone; (5) audit and return `CopyResult`. Use the views' `PricingZone`, `ZoneRate`, `ZoneRateSlab` getters; do not touch repositories.

- [ ] **Step 5: Run tests**

Run: `cd backend && mvn -q -Dtest=PricingZoneCopyServiceImplTest test`
Expected: all PASS.

- [ ] **Step 6: Commit**

```bash
git add backend/src/main/java/com/courier/modules/customerpricing backend/src/main/java/com/courier/shared/audit/domain/AuditAction.java backend/src/test/java/com/courier/modules/customerpricing
git commit -m "feat(customerpricing): copy a customer's pricing setup to another customer"
```

### Task 2: REST endpoint

**Files:**
- Modify: `backend/src/main/java/com/courier/modules/customerpricing/api/PricingZoneDtos.java` (add `CopyRequest`, `CopyResponse`)
- Modify: `backend/src/main/java/com/courier/modules/customerpricing/api/PricingZoneController.java` (add `copy`)
- Test: add to `backend/src/test/java/com/courier/modules/customerpricing/CustomerPricingTest.java` only if a controller-level test pattern exists there; otherwise verify live (Step 3).

**Interfaces:**
- Consumes: `PricingZoneCopyService.copy(UUID, UUID): CopyResult`.
- Produces: `POST /api/v1/pricing-zones/copy`, body `CopyRequest(@NotNull UUID sourceCustomerId, @NotNull UUID targetCustomerId)`, 200 `ApiResponse<CopyResponse(int zonesCreated, int locationsCreated, int ratesCopied)>`, message "Pricing setup copied".

- [ ] **Step 1: Add the DTO records and controller method** `copy(@Valid @RequestBody CopyRequest)` with `@Operation(summary = "Copy a customer's pricing zones and rates to another customer", description = "All-or-nothing; 422 lists every clash.")`, mapped `@PostMapping("/copy")` declared before the `/{id}` mappings, following the style of `create`.

- [ ] **Step 2: Compile and run the full pricing tests**

Run: `cd backend && mvn -q test -Dtest='*Pricing*'`
Expected: PASS.

- [ ] **Step 3: Verify live over HTTP.** Restart the backend (`DB_PORT=3307 SERVER_PORT=8081 mvn spring-boot:run -Dspring-boot.run.profiles=local`), log in as `admin@demo.test` / `Password@1234` (company `DEMO_LOGISTICS`), create two BUSINESS customers via `POST /customers`, give customer A zone "West" (district Pune, from the demo data) + a rate via `POST /pricing-zones` and `PUT /customer-rates/zone/{id}`, then `POST /pricing-zones/copy`. Expected: 200 with `{zonesCreated:1, locationsCreated:1, ratesCopied:1}`; the same call again returns 422 naming "West"; a second copy of a catch-all-only source returns 422 or applies per spec.

- [ ] **Step 4: Commit** `feat(customerpricing): POST /pricing-zones/copy`.

### Task 3: Frontend service + copy dialog

**Files:**
- Modify: `frontend/src/app/features/business-customer/business-customer.service.ts` (add `copySetup`)
- Modify: `frontend/src/app/core/models/pricing-zone.model.ts` (add `CopyPricingSetupRequest`, `CopyPricingSetupResponse`)
- Create: `frontend/src/app/features/business-customer/copy-rates-dialog.ts`
- Test: `frontend/src/app/features/business-customer/copy-rates-dialog.spec.ts`

**Interfaces:**
- Consumes: `POST /api/v1/pricing-zones/copy` (Task 2); `BusinessCustomerService.businessCustomers()` (existing, paged `Customer`).
- Produces: `BusinessCustomerService.copySetup(body: CopyPricingSetupRequest): Observable<CopyPricingSetupResponse>`; `CopyRatesDialog` (MatDialog data `{ targetCustomerId?: string }`) closing with `true` when a copy succeeded, else `false`.

- [ ] **Step 1: Write the failing spec** `copy-rates-dialog.spec.ts` in the style of `district-freight-copy-dialog.spec.ts`: (a) submit disabled until source and target are both chosen and differ; (b) source is never offered as a target; (c) `submit()` calls `copySetup({ sourceCustomerId, targetCustomerId })` and shows the three counts from the response; (d) a 422 error calls `notify.error` with the server's `message` and keeps the form editable; (e) `close()` returns `true` only after a successful copy.

- [ ] **Step 2: Run to verify failure**

Run: `cd frontend && npx ng test --watch=false --include='**/copy-rates-dialog.spec.ts'`
Expected: FAIL (component missing).

- [ ] **Step 3: Implement the model types, `copySetup`, and `CopyRatesDialog`**, copying the structure of `district-freight-copy-dialog.ts` (two `app-select` customer pickers fed by `businessCustomers()` labelled `customerCode · displayName`, summary text "Zones, their districts/cities and rate cards are copied. If anything clashes nothing is copied and the clashes are listed.", result chips for zones/locations/rates).

- [ ] **Step 4: Run spec**

Run: `cd frontend && npx ng test --watch=false --include='**/copy-rates-dialog.spec.ts'`
Expected: PASS.

- [ ] **Step 5: Commit** `feat(business-customer): copy rates dialog`.

### Task 4: Wire the button, verify in the browser, document

**Files:**
- Modify: `frontend/src/app/features/business-customer/customer-rate-list.ts` (header button + dialog open + reload on `true`)
- Modify: `MEMORY/modules/business-customer.md` and `MEMORY/CHANGELOG.md` (short entries, repo convention)

**Interfaces:**
- Consumes: `CopyRatesDialog` (Task 3).
- Produces: a "Copy rates from…" `app-button` (icon `content_copy`, variant `stroked`) in the page header, shown only when `canWrite()`; when the customer filter has a customer selected it is passed as `targetCustomerId`.

- [ ] **Step 1: Add the button and `MatDialog.open(CopyRatesDialog, { data: { targetCustomerId } })`**, reloading rows when the dialog closes with `true`.

- [ ] **Step 2: Typecheck and run the whole frontend spec suite**

Run: `cd frontend && npx tsc -p tsconfig.app.json --noEmit && npx ng test --watch=false`
Expected: no TS errors; only the pre-existing known failure(s) noted in `MEMORY/AI_CONTEXT.md` (156/157) remain.

- [ ] **Step 3: Verify in Chrome** with the Playwright scripts in the scratchpad (`pw/`): log in as `admin@demo.test`, open `/business-customer/rates`, click "Copy rates from…", pick A then B, submit, confirm the result chips and that B's zones now appear in the list; repeat the copy and confirm the clash message is shown and nothing changed.

- [ ] **Step 4: Add the doc entries**, then run the full backend suite once: `cd backend && mvn -q test` (expect all green).

- [ ] **Step 5: Commit** `feat(business-customer): copy rates from the Customer Rates screen`.

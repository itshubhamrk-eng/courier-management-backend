# Customer Box Rates Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A business customer can be set to Per Box; its freight is then number of boxes x the customer's rate for the destination district, from a CP-rate-style list uploaded from the customer's own Excel sheet.

**Architecture:** New `CustomerBoxRate` entity in the `customerpricing` module (CRUD + Excel import, shaped like District Level Freight). `customers.rate_type` picks the method. `FreightCalculationServiceImpl.calculate` (districtfreight) gets a number-of-packages argument and, for a PER_BOX customer, prices through a new port `CustomerBoxRateLookupPort` implemented in `customerpricing/infrastructure`. Frontend gets a Customer Box Rates page, a Rate type field on the customer form, and a "N boxes x ₹rate" label on booking.

**Tech Stack:** Spring Boot 3, JPA, Flyway, MySQL, Apache POI (existing import code), Angular 20 standalone components, Vitest via `ng test`.

**Spec:** `docs/superpowers/specs/2026-12-26-customer-rate-per-box-design.md`

## Global Constraints

- Flyway migration `V201__customer_box_rates.sql` (re-check the number against `origin/main` before merge).
- `rate_type` values exactly `PER_KG` and `PER_BOX`; default `PER_KG`; every existing customer stays `PER_KG`.
- Per-box freight = `numberOfPackages x ratePerBox`, money scale 2, HALF_UP. Weight never changes a per-box price.
- ODA rule identical to District Level Freight: ODA charge added only when the destination pincode is ODA **and** the row's `odaApplicable` is true. Default ODA charge on a new row `250.0000` (same as `DistrictLevelFreight`).
- Error copy (exact):
  - no row: `No box rate for <customer name> to <district name>. Add it under Customer Box Rates before booking.`
  - no/zero boxes: `Enter the number of boxes.`
- Permissions: reuse `CUSTOMER_RATE_READ/CREATE/UPDATE/DELETE` and `COMPANY_ADMIN`, exactly as `ZoneRateServiceImpl` does. No new permission rows.
- PER_KG customers, walk-in, CP, manual-rate bookings: behaviour unchanged (existing tests stay green untouched).
- Upload never deletes rows; same district + same rate in a sheet is fine; same district + different rates = error naming the rows and rates, nothing saved for that district, other districts still import.
- Commits: `git -c user.name="Softech" -c user.email="softech@Mac.lan" commit`, message ends `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`. Add a `MEMORY/CHANGELOG.md` entry (newest first, after "**Update this file at the end of every task.**") in the last task.
- Test commands: backend `cd backend && mvn -q test -Djava.awt.headless=true -Dtest=<Class>`; frontend from `frontend/`: `npx ng test --watch=false --include=<spec>`.

## Review Focus

1. Booking edit / recalculation of an already-booked per-box shipment (`freightForBooked`, ShipmentServiceImpl ~667 and ~909) must pass the shipment's stored `numberOfPackages`, not 1 — editing a 5-box booking must still say 5 boxes. Test in Task 4.
2. A desk-typed Rate/KG override (`ratePerKgOverride`) on a per-box booking must not silently turn it into weight x rate. Ruling: override is ignored for `CUSTOMER_BOX` (freight stays boxes x rate). Test in Task 4.
3. Excel cells read as numbers vs text: pincode `403601` arrives as numeric `403601.0`; rate `350` as `350.0`. Must resolve. Test in Task 3 (Jockey-shaped sheet built with numeric cells).
4. Header variants: Jockey's sheet has `Pin Code`, `Rate Per Box`, extra columns (`Sr. No.`, `Location1`, `Locality`, `City`) and a leading-space city value. Extra columns ignored, header match case/space-insensitive. Test in Task 3.
5. Customer switched to PER_BOX with no box rates yet: live preview and Confirm Booking both refuse with the exact "No box rate…" copy, never fall back to zones or CP rates. Test in Task 4.

---

### Task 1: Customer rate type + migration

**Files:**
- Create: `backend/src/main/resources/db/migration/V201__customer_box_rates.sql`
- Create: `backend/src/main/java/com/courier/modules/customer/domain/CustomerRateType.java`
- Modify: `customer/domain/Customer.java`, `customer/application/command/CreateCustomerCommand.java`, `UpdateCustomerCommand.java`, `customer/application/CustomerServiceImpl.java`, `customer/api/dto/CreateCustomerRequest.java`, `UpdateCustomerRequest.java`, `CustomerResponse.java`, `customer/api/CustomerMapper.java` (follow how `cft` flows through each)
- Test: existing `backend/src/test/java/com/courier/modules/customer/application/CustomerServiceImplTest.java` (add cases)

**Interfaces:**
- Produces: `enum CustomerRateType { PER_KG, PER_BOX }`; `Customer.getRateType()` (never null); request/response field `rateType` (string, optional on requests: null keeps current value on update, `PER_KG` on create).
- Produces table `customer_box_rates` used by Task 2.

- [ ] **Step 1: Migration.** `ALTER TABLE customers ADD COLUMN rate_type VARCHAR(10) NOT NULL DEFAULT 'PER_KG'`. `CREATE TABLE customer_box_rates` with the same id/audit/soft-delete/version columns as `district_level_freight` (copy that table's DDL shape), plus `company_id BINARY(16) NOT NULL`, `customer_id BINARY(16) NOT NULL`, `district_id BINARY(16) NOT NULL`, `rate_per_box DECIMAL(12,4) NOT NULL`, `oda_applicable BIT NOT NULL DEFAULT 1`, `oda_charge DECIMAL(12,4) NOT NULL DEFAULT 250.0000`, `status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE'`; index `(company_id, customer_id, district_id)`. Uniqueness among non-deleted rows is enforced in the service (soft delete keeps old rows).
- [ ] **Step 2: Failing tests** in `CustomerServiceImplTest`: `createDefaultsRateTypeToPerKg` (command rateType null, saved customer `PER_KG`); `createKeepsPerBox` (`PER_BOX` saved); `updateWithNullRateTypeKeepsCurrent`.
- [ ] **Step 3: Run** `mvn -q test -Dtest=CustomerServiceImplTest` — Expected: compile failure / FAIL on missing `rateType`.
- [ ] **Step 4: Implement** the field end to end (JPA `@Enumerated(STRING) @Column(name="rate_type", nullable=false, length=10)`), mirroring `cft`. Bulk Excel customer import leaves it at default.
- [ ] **Step 5: Run** same test — Expected: PASS. Then `mvn -q test -Dtest='Customer*'` — PASS.
- [ ] **Step 6: Commit** `feat(customer): rate type per kg or per box`.

### Task 2: Customer box rate list (entity, service, API)

**Files:**
- Create in `backend/src/main/java/com/courier/modules/customerpricing/`: `domain/CustomerBoxRate.java`, `domain/CustomerBoxRateRepository.java`, `application/CustomerBoxRateService.java`, `application/CustomerBoxRateServiceImpl.java`, `api/CustomerBoxRateController.java`, `api/CustomerBoxRateDtos.java`
- Test: `backend/src/test/java/com/courier/modules/customerpricing/application/CustomerBoxRateServiceImplTest.java`

**Interfaces:**
- Consumes: Task 1 table; `CustomerService` (to check the customer exists, is a TBB/business customer, same company — same check `PricingZoneServiceImpl` uses); district lookup the same way `DistrictLevelFreightServiceImpl` validates a district.
- Produces:
  - `CustomerBoxRate extends CompanyOwnedEntity` with `customerId, districtId, ratePerBox, odaApplicable, odaCharge, status (DistrictFreightStatus-like ACTIVE/INACTIVE)`.
  - `CustomerBoxRateRepository.findActive(UUID companyId, UUID customerId, UUID districtId): Optional<CustomerBoxRate>`; `findByCustomer(UUID companyId, UUID customerId): List<CustomerBoxRate>`; `findByCustomerAndDistrict(...)` (non-deleted, any status).
  - `CustomerBoxRateService`: `View create(SaveCommand)`, `View update(UUID id, SaveCommand)`, `List<View> list(UUID customerId)`, `void delete(UUID id)`, `View activate(UUID id)`, `View deactivate(UUID id)`; `record SaveCommand(UUID customerId, UUID districtId, BigDecimal ratePerBox, Boolean odaApplicable, BigDecimal odaCharge, Long expectedVersion)`; `record View(UUID id, UUID customerId, UUID districtId, String districtName, String stateName, BigDecimal ratePerBox, boolean odaApplicable, BigDecimal odaCharge, String status, Long version)`.
  - REST `/api/v1/customer-box-rates`: `GET ?customerId=`, `POST`, `PUT /{id}`, `DELETE /{id}`, `PATCH /{id}/activate`, `PATCH /{id}/deactivate`. `@PreAuthorize` strings copied from `ZoneRateServiceImpl` (READ / WRITE + CUSTOMER_RATE_*).

- [ ] **Step 1: Failing tests:** `createSavesRow` (rate 300, oda default applicable + 250); `createRejectsZeroRate` (BusinessRuleException "Rate per box must be greater than zero."); `createRejectsDuplicateDistrict` (second active row same customer+district → "<district> already has a box rate for this customer."); `createRejectsNonBusinessCustomer`; `listReturnsOnlyThatCustomer`; `deleteSoftDeletes`.
- [ ] **Step 2: Run** `mvn -q test -Dtest=CustomerBoxRateServiceImplTest` — Expected: compile failure.
- [ ] **Step 3: Implement** entity (validation in the entity like `DistrictLevelFreight.requireNonNegative`), repository (Spring Data, `deleted = false` filters as sibling repos do), service, DTOs, controller.
- [ ] **Step 4: Run** — Expected: PASS.
- [ ] **Step 5: Commit** `feat(customer-pricing): customer box rate list`.

### Task 3: Excel upload (preview + import + template)

**Files:**
- Create: `backend/src/main/java/com/courier/modules/customerpricing/application/CustomerBoxRateExcelImportService.java`
- Modify: `customerpricing/api/CustomerBoxRateController.java` (add `GET /template`, `POST /import/preview`, `POST /import`, multipart `file` + `customerId` request param — same shape as `DistrictLevelFreightController` lines 174-200)
- Test: `backend/src/test/java/com/courier/modules/customerpricing/application/CustomerBoxRateExcelImportServiceTest.java`

**Interfaces:**
- Consumes: Task 2 service/repository; pincode -> district via `PincodeCoverageLookupPort.findByPincode(String)` (district id/name); district by name the way `DistrictLevelFreightExcelImportService` resolves it; header normalising helpers in `districtfreight/application/FreightSheetParsing.java` (reuse, don't copy).
- Produces: `ImportResult preview(UUID customerId, MultipartFile file)` and `ImportResult importRates(UUID customerId, MultipartFile file)`; `record ImportResult(int totalRows, int okDistricts, int failedRows, List<RowResult> rows)`; `record RowResult(int rowNumber, String pincode, String districtName, BigDecimal ratePerBox, String status /* OK, CREATED, UPDATED, ERROR */, String message)`. `byte[] template()` with headers `District | Pin Code | Rate Per Box | ODA Applicable | ODA Charge`.

Rules: columns found by normalised header (`rateperbox`, `pincode`/`pin`, `district`, `odaapplicable`, `odacharge`); a header row is required and must have Rate Per Box plus Pin Code or District. District column wins over Pin Code when both are filled. Rows grouped by district: one distinct rate = one upsert (update existing non-deleted row for that customer+district, else create); several rates = every row of that district ERROR `"<district> has different rates in this sheet: ₹250 (rows 5, 9), ₹300 (row 12). Keep one rate per district."`. Blank rows skipped. Preview writes nothing.

- [ ] **Step 1: Failing tests** (build workbooks in-test with POI, numeric cells for pin and rate):
  - `jockeyShapedSheetImports` — headers `Sr. No., Location1, Locality, City, Pin Code, Rate Per Box`; rows 403601/350, 403206/350, 403521/350 (two pins in the same district must group); assert one row per district created, rate 350.
  - `conflictingRatesInOneDistrictFailThatDistrictOnly` — two pins of one district at 250 and 300 plus one other district at 300: conflict rows ERROR with the exact message, other district CREATED, repository has 1 row.
  - `unknownPincodeIsRowError` — `"Pincode 999999 is not on file."`.
  - `reuploadUpdatesAndNeverDeletes` — existing rows A=250, B=300; sheet has A=280 only: A updated to 280, B untouched.
  - `previewWritesNothing`.
  - `missingRateColumnRejected` — BusinessRuleException `"The sheet needs a Rate Per Box column and a Pin Code or District column."`.
- [ ] **Step 2: Run** `mvn -q test -Dtest=CustomerBoxRateExcelImportServiceTest` — Expected: compile failure.
- [ ] **Step 3: Implement** service + endpoints.
- [ ] **Step 4: Run** — Expected: PASS.
- [ ] **Step 5: Commit** `feat(customer-pricing): upload customer box rates from Excel`.

### Task 4: Per-box freight in booking

**Files:**
- Create: `backend/src/main/java/com/courier/modules/districtfreight/domain/CustomerBoxRateLookupPort.java`, `backend/src/main/java/com/courier/modules/customerpricing/infrastructure/CustomerBoxRateDirectory.java` (adapter, like `master/infrastructure/MasterDistrictFreightCoverageDirectory.java`)
- Modify: `districtfreight/domain/FreightRateSource.java` (add `CUSTOMER_BOX`), `districtfreight/application/FreightCalculationService.java`, `FreightCalculationServiceImpl.java`, `FreightCalculationResult.java`, `districtfreight/api/dto/FreightCalculationRequest.java`, `FreightCalculationResponse.java`, `DistrictLevelFreightMapper.java`, `DistrictLevelFreightController.java` (`calculate`), `shipment/application/ShipmentServiceImpl.java` (call sites ~514, ~667, ~909 and `freightForBooked`, `effectiveFreight`)
- Test: `backend/src/test/java/com/courier/modules/districtfreight/application/FreightCalculationServiceImplTest.java`, plus a case in the existing ShipmentServiceImpl test that covers edit (find with `git grep -l freightForBooked backend/src/test`; if none, add to `ShipmentServiceImplTest`).

**Interfaces:**
- Consumes: Task 1 `CustomerRateType`; Task 2 `CustomerBoxRateRepository.findActive`.
- Produces:
  - Port: `Optional<String> perBoxCustomerName(UUID companyId, UUID customerId)` (present only when the customer is PER_BOX) and `Optional<BoxRateRef> findActive(UUID companyId, UUID customerId, UUID districtId)`, `record BoxRateRef(UUID id, BigDecimal ratePerBox, boolean odaApplicable, BigDecimal odaCharge)`.
  - New overload `FreightCalculationResult calculate(UUID bookingBranchId, String destinationPincode, UUID destinationAreaId, BigDecimal chargeableWeight, UUID businessCustomerId, BigDecimal declaredValue, Integer numberOfPackages)`; the existing 6-arg method delegates with `null` packages (non-per-box paths ignore it).
  - `FreightCalculationResult` gains `Integer boxes` and `BigDecimal ratePerBox` (null unless `rateSource == CUSTOMER_BOX`); keep the existing constructors compiling (add to canonical, default null in the others).
  - `FreightCalculationRequest.numberOfPackages` (`@Min(0) Integer`, optional); `FreightCalculationResponse.boxes`, `ratePerBox`.

Behaviour for a PER_BOX `businessCustomerId`, checked before `priceFromCustomerZone`: packages null/<1 → `Enter the number of boxes.`; no active row → the exact "No box rate…" copy; else `baseFreight = packages x ratePerBox`, ODA per Global Constraints, `weightSlabLabel = "<n> box(es) x ₹<rate>"`, `ratePerKg = null`, `customerZoneName = null`, `customerExtraCharges = 0`, `rateSource = CUSTOMER_BOX`, `matchedFreightId = row id`. `effectiveFreight` returns `baseFreight` unchanged when `rateSource == CUSTOMER_BOX` even if an override was sent.

- [ ] **Step 1: Failing tests** in `FreightCalculationServiceImplTest`: `perBoxCustomerPricesBoxesTimesRate` (3 boxes x 300 = 900.00, source CUSTOMER_BOX, boxes 3, ratePerBox 300, weight 50 kg changes nothing); `perBoxAddsOdaWhenPincodeAndRowAllowIt` (ODA pincode, row applicable 250 → total 1150.00); `perBoxSkipsOdaWhenRowNotApplicable`; `perBoxWithoutDistrictRateRefuses` (exact copy, zones never consulted — verify `zoneRateService` no interaction); `perBoxWithZeroBoxesRefuses`; `perKgCustomerStillUsesZones` (port returns empty name → zone path as before).
- [ ] **Step 2: Failing tests** in the shipment test: `editingPerBoxBookingKeepsStoredBoxCount` (stored 5 packages → calculate called with 5); `rateOverrideIgnoredForPerBox`.
- [ ] **Step 3: Run** both test classes — Expected: compile failure.
- [ ] **Step 4: Implement** port + adapter + calculation branch + DTO/mapper fields; pass `command.numberOfPackages()` at create, the shipment's stored `getNumberOfPackages()` (or the edit command's value when it changes it) in `freightForBooked`, `request.numberOfPackages()` in the controller.
- [ ] **Step 5: Run** both classes — Expected: PASS. Then full backend suite `mvn -q test -Djava.awt.headless=true` — Expected: BUILD SUCCESS.
- [ ] **Step 6: Commit** `feat(freight): price per-box customers from their district box rates`.

### Task 5: Customer Box Rates page (frontend)

**Files:**
- Create: `frontend/src/app/core/models/customer-box-rate.model.ts`, `frontend/src/app/features/business-customer/customer-box-rate.service.ts`, `frontend/src/app/features/business-customer/customer-box-rates.ts` (+ `.spec.ts`)
- Modify: `frontend/src/app/core/config/api-endpoints.ts` (`customerBoxRates: '/customer-box-rates'`), `frontend/src/app/app.routes.ts` (path `business-customer/box-rates`, title `Customer Box Rates`, same guard/data as `business-customer/pricing-zones`), `frontend/src/app/core/navigation/navigation.config.ts` (entry after `customer-rates`: `{ id: 'customer-box-rates', title: 'Box Rates', icon: 'inventory_2', route: '/business-customer/box-rates', permission: 'CUSTOMER_RATE_READ', roles: COMPANY_ONLY }`)

**Interfaces:**
- Consumes: Task 2/3 REST shapes (`View`, `ImportResult`, `RowResult` as TS interfaces with the same field names).
- Produces: `CustomerBoxRateService` with `list(customerId)`, `create(body)`, `update(id, body)`, `remove(id)`, `activate(id)`, `deactivate(id)`, `preview(customerId, file)`, `import(customerId, file)`, `template()`.

Page layout copies `district-level-freight/district-freight-list.ts`: business-customer picker (`ui-select`, TBB customers only) at top; table District / State / Rate per box / ODA / ODA charge / Status / actions; inline add/edit form (district picker, rate, ODA toggle, ODA charge); Upload Excel button → preview table showing every RowResult with ERROR rows highlighted and an Import button that is disabled when no OK rows; Download template. Shows a note when the picked customer's rate type is PER_KG: "This customer is priced per kg. Set Rate type to Per Box on the customer to use these rates."

- [ ] **Step 1: Failing spec** `customer-box-rates.spec.ts`: `loads rates for the picked customer`; `preview shows error rows and counts`; `import button disabled when preview has no OK rows`; `shows per-kg note for PER_KG customer`.
- [ ] **Step 2: Run** `npx ng test --watch=false --include=src/app/features/business-customer/customer-box-rates.spec.ts` — Expected: FAIL (component missing).
- [ ] **Step 3: Implement** model, service, component, route, menu entry.
- [ ] **Step 4: Run** — Expected: PASS.
- [ ] **Step 5: Commit** `feat(frontend): customer box rates page with Excel upload`.

### Task 6: Rate type on customer form + booking label + finish

**Files:**
- Modify: `frontend/src/app/core/models/customer.model.ts` (`rateType?: 'PER_KG' | 'PER_BOX'`), `frontend/src/app/features/customer/components/customer-form.ts` (Rate type select, shown for business customers, next to `cft`), `frontend/src/app/core/models/district-level-freight.model.ts` (`numberOfPackages?`, `boxes?`, `ratePerBox?`, `'CUSTOMER_BOX'` in `FreightRateSource`), `frontend/src/app/features/shipment/shipment-create.ts` (~1884 send `numberOfPackages`; re-run calculation when packages change; label), `frontend/src/app/features/shipment/quick-booking.ts` (~679 same), `frontend/src/app/features/shipment/consignment-booking.ts` (label where `customerZoneName` hint shows), `frontend/src/app/features/shipment/rate-source-label.util.ts` (`CUSTOMER_BOX` → `` `${boxes} box(es) × ₹${ratePerBox}` ``), `MEMORY/CHANGELOG.md`
- Test: `customer-form.spec.ts` (existing or new), `rate-source-label.util.spec.ts`, `shipment-create.spec.ts`

**Interfaces:**
- Consumes: Task 1 `rateType`; Task 4 request/response fields.

- [ ] **Step 1: Failing specs:** customer form `sends rateType PER_BOX when chosen` and `defaults to PER_KG`; label util `CUSTOMER_BOX gives "3 box(es) × ₹300"`; shipment-create `freight request carries numberOfPackages` and `changing packages recalculates freight for a per-box customer`.
- [ ] **Step 2: Run** those specs — Expected: FAIL.
- [ ] **Step 3: Implement.** Where the booking shows Rate/KG for a `CUSTOMER_BOX` result, show the box label instead and hide the Rate/KG override input.
- [ ] **Step 4: Run** specs — PASS. Full frontend `npx ng test --watch=false` then `npx ng build` — Expected: all pass, build OK.
- [ ] **Step 5: Changelog** entry: "Business customers can be priced per box: Rate type on the customer, Customer Box Rates page (district + rate per box, Excel upload of the customer's own sheet), booking prices boxes x district rate."
- [ ] **Step 6: Commit** `feat(frontend): rate type on customer and per-box freight in booking`.
- [ ] **Step 7: Local check** (user preference "test it locally first"): run backend + frontend on free ports against a scratch DB, set one TBB customer to Per Box, upload `/Users/softech/Downloads/Jockey Location Details..xlsx` (preview must list the 4 conflicting districts), fix by hand in preview copy, book a 3-box shipment to a covered pincode, confirm summary "3 box(es) × ₹…" and total. No prod bookings.

# CP Box Rates Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A CP branch can be priced per box as a whole: its own rate per To district, set on a screen or by Excel, used for bookings at that CP that have no business customer.

**Architecture:** `branches.rate_type` (PER_KG default / PER_BOX) in the company module, plus a new `cp_box_rates` table owned by the `districtfreight` module, which already owns the CP's per-kg rates (District Level Freight). `FreightCalculationServiceImpl` adds one step: no business customer + PER_BOX CP gives boxes × CP box rate. Everything mirrors Customer Box Rates (`modules/customerpricing/*BoxRate*`), without a From district.

**Tech Stack:** Spring Boot, JPA, Flyway, MySQL, Apache POI; Angular 20 standalone components.

**Spec:** `docs/superpowers/specs/2026-12-28-cp-box-rates-design.md`

## Global Constraints

- Migration file: `backend/src/main/resources/db/migration/V204__cp_box_rates.sql`. Check V204 is still free on `origin/main` before pushing; renumber if not.
- `branches.rate_type VARCHAR(10) NOT NULL DEFAULT 'PER_KG'`. Existing branches stay PER_KG.
- Only a CP branch can be PER_BOX. Only a company admin may change the rate type.
- Defaults for a new box rate: ODA applicable = Yes, ODA charge = 250.
- One live (not deleted) row per CP + To district, enforced in the service. Soft-deleted rows are kept.
- Pricing order: business customer picked → customer rules (unchanged) · else PER_BOX CP → CP box rate · else today's per-kg flow (unchanged).
- A PER_BOX CP never falls back to District Level Freight or to the home-district lane.
- Exact copy: missing rate → `No box rate for CP <branchCode> to <districtName>. Add it under CP Box Rates before booking.`; missing boxes → `Enter the number of boxes.`; wrong branch → `Box rates are only for CP branches.`; non-CP asking PER_BOX → `Only a CP branch can be priced per box.`; non-admin changing it → `Only a company admin may change the rate type.`
- Write access: `hasRole(COMPANY_ADMIN)`, as District Level Freight. Read: `isAuthenticated()`.
- Excel template headers: `District`, `Pin Code`, `Rate Per Box`, `ODA Applicable`, `ODA Charge`. District wins over Pin Code. One rate per district per sheet.
- Rate source enum value: `CP_BOX`.
- The mobile app is not changed.
- Commits: `git -c user.name="Softech" -c user.email="softech@Mac.lan" commit`, message ending `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.
- Backend tests: `cd backend && mvn -q test -Djava.awt.headless=true` (single class: add `-Dtest=ClassName`). Frontend: `cd frontend && npx ng test --watch=false` and `npx ng build`.

## Review Focus

- A CP switched to Per Box with no rates yet: every walk-in booking is refused with the "No box rate…" message, never priced per kg (Task 4 test `perBoxCpWithoutRateIsRefused`).
- A Per Box CP retyped to Hub/Branch: the rate type drops to PER_KG, so it never prices per box (Task 1 test `retypingPerBoxCpDropsToPerKg`).
- A Rate/KG typed by the clerk on a per-box CP booking: ignored, and not stored as an override: `ShipmentServiceImpl` checks `FreightRateSource.isPerBox()` (Task 4 test `FreightRateSourceTest.isPerBoxOnlyForBoxSources`).
- A per-kg business customer booked at a Per Box CP: the customer's zone rate prices it, not the CP box rate (Task 4 test `customerPickedAtPerBoxCpUsesCustomerRules`).
- A Pin Code row whose pin is not on file, or two rates for one district in one sheet: that row/district errors in the preview and the others still save (Task 3 tests).

---

### Task 1: Branch rate type

**Files:**
- Create: `backend/src/main/resources/db/migration/V204__cp_box_rates.sql`
- Create: `backend/src/main/java/com/courier/modules/company/domain/BranchRateType.java`
- Modify: `company/domain/Branch.java`, `company/api/dto/CreateBranchRequest.java`, `UpdateBranchRequest.java`, `BranchResponse.java`, `company/api/BranchMapper.java`, `company/application/command/CreateBranchCommand.java`, `UpdateBranchCommand.java`, `company/application/BranchServiceImpl.java`, `company/infrastructure/CompanyDistrictFreightBranchDirectory.java`, `districtfreight/domain/BranchLookupPort.java`
- Test: `backend/src/test/java/com/courier/modules/company/application/BranchServiceImplTest.java`

**Interfaces:**
- Produces: `enum BranchRateType { PER_KG, PER_BOX }`; `Branch.getRateType()`; request/command/response field `rateType` (null on create = PER_KG, null on update = keep); `BranchLookupPort.BranchRef` gains a trailing `BranchRateType rateType` component (keep the existing shorter constructors, defaulting to PER_KG).

- [ ] **Step 1: Write the migration.** V204 holds the whole feature's schema: `ALTER TABLE branches ADD COLUMN rate_type VARCHAR(10) NOT NULL DEFAULT 'PER_KG';` and `CREATE TABLE cp_box_rates` with the same columns as `customer_box_rates` (V201) but `branch_id BINARY(16) NOT NULL` in place of `customer_id`, no `from_district_id`, index `idx_cp_box_rates_lookup (company_id, branch_id, district_id)`, comment `'Per-box rate per CP branch and destination District, with ODA'`.
- [ ] **Step 2: Write failing tests in `BranchServiceImplTest`:**
  - `createCpPerBoxStoresRateType`: admin creates a CP with `rateType=PER_BOX` → saved branch `getRateType() == PER_BOX`.
  - `createWithoutRateTypeIsPerKg`: null → `PER_KG`.
  - `nonCpCannotBePerBox`: HUB with `PER_BOX` → `BusinessRuleException("Only a CP branch can be priced per box.")`.
  - `onlyAdminChangesRateType`: a non-admin user changes PER_KG→PER_BOX → `ForbiddenException("Only a company admin may change the rate type.")`.
  - `updateWithNullRateTypeKeepsIt`: PER_BOX CP updated with null → still PER_BOX.
  - `retypingPerBoxCpDropsToPerKg`: admin changes a PER_BOX CP to HUB → `PER_KG`.
- [ ] **Step 3: Run** `mvn -q test -Dtest=BranchServiceImplTest -Djava.awt.headless=true`. Expected: the new tests fail.
- [ ] **Step 4: Implement.** Add `rateType` next to `rateLevel` everywhere it is carried. Resolve it beside `resolveRateSetup` with the same rules (null keeps, admin-only change, non-CP forced to PER_KG and an explicit PER_BOX request on a non-CP refused). Add `rateType` to the audit snapshot (`v.put("rateType", ...)`). The directory fills `BranchRef.rateType`.
- [ ] **Step 5: Run** the class, then the full backend suite. Expected: PASS.
- [ ] **Step 6: Commit** `feat(branch): CP rate type per kg or per box`.

### Task 2: CP box rate list (domain + service)

**Files:**
- Create: `districtfreight/domain/CpBoxRate.java`, `districtfreight/domain/CpBoxRateRepository.java`, `districtfreight/application/CpBoxRateService.java`, `districtfreight/application/CpBoxRateServiceImpl.java`
- Modify: `shared/audit/domain/AuditAction.java`
- Test: `backend/src/test/java/com/courier/modules/districtfreight/application/CpBoxRateServiceImplTest.java`

**Interfaces:**
- Consumes: `BranchLookupPort.findBranch(branchId, companyId)` (branch type `"CP"`); `DistrictLookupPort` for district name/state/active.
- Produces:
  - `CpBoxRate extends CompanyOwnedEntity` (`branchId`, `districtId`, `ratePerBox`, `odaApplicable`, `odaCharge`, `status` as `DistrictFreightStatus`, `isActive()`, `activate()`, `deactivate()`, `applyInvariants()` with the same checks as `CustomerBoxRate`).
  - `CpBoxRateRepository`: `findByIdWithinCompany(id, companyId)`, `findActive(companyId, branchId, districtId)`, `findByBranchAndDistrict(companyId, branchId, districtId)`, `findByBranch(companyId, branchId)`, `lockBranch(companyId, branchId)`; all skip deleted rows.
  - `CpBoxRateService`: `record SaveCommand(UUID branchId, UUID districtId, BigDecimal ratePerBox, Boolean odaApplicable, BigDecimal odaCharge, Long expectedVersion)`; `record View(UUID id, UUID branchId, UUID districtId, String districtName, String stateName, BigDecimal ratePerBox, boolean odaApplicable, BigDecimal odaCharge, String status, Long version)`; `enum UpsertOutcome { CREATED, UPDATED }`; `void requireBoxRateCp(UUID branchId)`; `View create(SaveCommand)`; `View update(UUID id, SaveCommand)`; `UpsertOutcome upsert(SaveCommand)`; `List<View> list(UUID branchId)` (by district name); `void delete(UUID id)`; `View activate(UUID id)`; `View deactivate(UUID id)`.
  - Audit actions `CP_BOX_RATE_SAVED`, `CP_BOX_RATE_ACTIVATED`, `CP_BOX_RATE_DEACTIVATED`, `CP_BOX_RATE_DELETED`.

- [ ] **Step 1: Write failing tests**, modelled on `CustomerBoxRateServiceImplTest`:
  - `createDefaultsOda`: null ODA fields → `odaApplicable=true`, `odaCharge=250.0000`.
  - `createForNonCpIsRefused`: branch type `HUB` → `BusinessRuleException("Box rates are only for CP branches.")`.
  - `secondLiveRowForSameDistrictIsRefused`: a live row exists for CP+district → create refuses (same message style as the customer service's duplicate check).
  - `upsertUpdatesExistingAndKeepsStatus`: inactive row + upsert → rate changed, still inactive, outcome `UPDATED`.
  - `deletedRowDoesNotBlockNewOne`: soft-deleted row + create → succeeds.
  - `listSortsByDistrictName`.
- [ ] **Step 2: Run** `-Dtest=CpBoxRateServiceImplTest`. Expected: fail (classes missing).
- [ ] **Step 3: Implement**, copying `CustomerBoxRateServiceImpl`'s structure (lock the branch row before writes, version check on update, audit on every write) and dropping From district. `@PreAuthorize`: read `isAuthenticated()`, writes `hasRole(COMPANY_ADMIN)`.
- [ ] **Step 4: Run** the class. Expected: PASS.
- [ ] **Step 5: Commit** `feat(cp-box-rates): CP box rate list`.

### Task 3: Excel import, controller, API

**Files:**
- Create: `districtfreight/application/BoxRateSheet.java`, `districtfreight/application/CpBoxRateExcelImportService.java`, `districtfreight/api/CpBoxRateController.java`, `districtfreight/api/CpBoxRateDtos.java`
- Modify: `customerpricing/application/CustomerBoxRateExcelImportService.java` (use `BoxRateSheet`)
- Test: `districtfreight/application/CpBoxRateExcelImportServiceTest.java`; existing `CustomerBoxRateExcelImportServiceTest` must pass unchanged.

**Interfaces:**
- Consumes: `CpBoxRateService` (Task 2), `DistrictLookupPort.findDistrictByName`, `PincodeCoverageLookupPort.findByPincode`.
- Produces:
  - `public final class BoxRateSheet` with `public record Row(int rowNumber, String district, String pincode, String rate, String odaApplicable, String odaCharge)`, `public static List<Row> read(MultipartFile file)` (header matching, blank-row skipping and the "No data rows found…" error, moved out of the customer import as-is) and `public static byte[] template()` (the five headers).
  - `CpBoxRateExcelImportService`: `ImportResult preview(UUID branchId, MultipartFile file)`, `ImportResult importRates(UUID branchId, MultipartFile file)`, `byte[] template()`; `RowResult`/`ImportResult` records shaped like the customer ones (`totalRows`, `okDistricts`, `failedRows`, `rows`).
  - REST `/api/v1/cp-box-rates`: `GET ?branchId=`, `POST`, `PUT /{id}`, `DELETE /{id}`, `PATCH /{id}/activate`, `PATCH /{id}/deactivate`, `GET /template` (file `cp-box-rates-template.xlsx`), `POST /import/preview` and `POST /import` (multipart `file` + `branchId`). `SaveRequest(@NotNull UUID branchId, @NotNull UUID districtId, @NotNull ratePerBox, Boolean odaApplicable, BigDecimal odaCharge, Long version)` with the same validation annotations as `CustomerBoxRateDtos.SaveRequest`; `BoxRateResponse` mirrors `CpBoxRateService.View`.

- [ ] **Step 1: Write failing tests** in `CpBoxRateExcelImportServiceTest`:
  - `districtColumnWinsOverPin`: row with District `Kolhapur` and a pin in another district → saved under Kolhapur.
  - `pinNotOnFileErrorsThatRowOnly`: one bad pin, one good row → `failedRows=1`, `okDistricts=1`, message `Pincode 999999 is not on file.`
  - `mixedRatesForOneDistrictRefuseThatDistrict`: two rows, same district, 300 and 350 → that district errors, others save.
  - `previewWritesNothing`: service `upsert` never called.
  - `nonCpBranchIsRefused`: `requireBoxRateCp` throws → preview throws `Box rates are only for CP branches.`
- [ ] **Step 2: Run** `-Dtest=CpBoxRateExcelImportServiceTest`. Expected: fail.
- [ ] **Step 3: Extract `BoxRateSheet`** from the customer import, then run `-Dtest=CustomerBoxRateExcelImportServiceTest`. Expected: PASS with no test edits.
- [ ] **Step 4: Implement** `CpBoxRateExcelImportService` (same row validation, grouping and per-district save as the customer import, keyed by branch, no From district; writes `@PreAuthorize(hasRole(COMPANY_ADMIN))`), the DTOs and the controller (copy `CustomerBoxRateController`'s shape, `@Tag(name = "CP Box Rates")`).
- [ ] **Step 5: Run** both import test classes plus the full backend suite. Expected: PASS.
- [ ] **Step 6: Commit** `feat(cp-box-rates): Excel import and API`.

### Task 4: Booking prices a per-box CP

**Files:**
- Modify: `districtfreight/domain/FreightRateSource.java`, `districtfreight/application/FreightCalculationServiceImpl.java`, `shipment/application/ShipmentServiceImpl.java` (the two `== FreightRateSource.CUSTOMER_BOX` checks)
- Test: `districtfreight/application/FreightCalculationServiceImplTest.java`, `FreightRateSourceTest.java` (create)

**Interfaces:**
- Consumes: `BranchRef.rateType()` (Task 1), `CpBoxRateRepository.findActive(companyId, branchId, districtId)` (Task 2).
- Produces: `FreightRateSource.CP_BOX`; `boolean FreightRateSource.isPerBox()` (true for `CUSTOMER_BOX` and `CP_BOX`). The `FreightCalculationResult` for CP_BOX fills `boxes` and `ratePerBox` like CUSTOMER_BOX.

- [ ] **Step 1: Write failing tests** in `FreightCalculationServiceImplTest`:
  - `perBoxCpPricesBoxesTimesRate`: PER_BOX CP, no customer, rate 150, 3 boxes, non-ODA pin → base 450.00, total 450.00, source `CP_BOX`, `boxes=3`, `ratePerBox=150`.
  - `perBoxCpAddsOdaWhenBothOda`: rate ODA 350 + ODA pin → total = boxes × rate + 350.00.
  - `perBoxCpWithoutRateIsRefused`: no row → `No box rate for CP CP-STR to Nagpur. Add it under CP Box Rates before booking.` and District Level Freight is never queried.
  - `perBoxCpInactiveRateIsRefused`: `findActive` empty for an inactive row → same message.
  - `perBoxCpWithoutBoxesIsRefused`: `numberOfPackages` null or 0 → `Enter the number of boxes.`
  - `customerPickedAtPerBoxCpUsesCustomerRules`: per-kg customer with a zone → priced from the zone, CP box rate never queried.
  - `perKgCpUnchanged`: PER_KG CP → existing District Level Freight path.
  - `FreightRateSourceTest.isPerBoxOnlyForBoxSources`.
- [ ] **Step 2: Run** `-Dtest='FreightCalculationServiceImplTest,FreightRateSourceTest'`. Expected: new tests fail.
- [ ] **Step 3: Implement.** In `calculate`, after the business-customer block and before `findRate`: if `branch.rateType() == PER_BOX`, return `priceFromCpBoxRate(...)` (same result shape as `priceFromBoxRate`, source `CP_BOX`). Replace both `== FreightRateSource.CUSTOMER_BOX` checks in `ShipmentServiceImpl` with `.isPerBox()`. Update the `FreightRateSource` javadoc.
- [ ] **Step 4: Run** the classes, then the full backend suite. Expected: PASS.
- [ ] **Step 5: Commit** `feat(cp-box-rates): booking at a per-box CP prices per box`.

### Task 5: Frontend

**Files:**
- Modify: `frontend/src/app/features/branch/components/branch-form.ts` (+spec), `features/branch/branch-view.ts` (+spec), branch model in `core/models`, `core/config/api-endpoints.ts`, `core/navigation/navigation.config.ts`, `app.routes.ts`, `features/shipment/rate-source-label.util.ts` (+spec), `core/models/district-level-freight.model.ts` (rate source union gets `'CP_BOX'`)
- Create: `core/models/cp-box-rate.model.ts`, `features/district-level-freight/cp-box-rate.service.ts`, `features/district-level-freight/cp-box-rates.ts`, `features/district-level-freight/cp-box-rates.spec.ts`

**Interfaces:**
- Consumes: `/api/v1/cp-box-rates` (Task 3), branch `rateType` (Task 1).
- Produces: route `/cp-box-rates` (title `CP Box Rates`, `roles: COMPANY_ONLY`); nav item `{ id: 'cp-box-rates', title: 'CP Box Rates', icon: 'inventory_2', route: '/cp-box-rates', roles: COMPANY_ONLY }` placed after District to District Freight.

- [ ] **Step 1: Write failing specs:**
  - branch-form: `Rate type` select (Per Kg / Per Box) shows only when branch type is CP; switching type away from CP resets it to `PER_KG`; payload carries `rateType`.
  - branch-view: shows `Rate type: Per Box` for a PER_BOX CP; hidden for non-CP.
  - cp-box-rates: lists only CP branches in the picker; shows the hint `Pick the CP first.` until one is picked; loads rows for the picked CP; Upload sends `branchId`; a load error shows a message rather than a broken page (catchError).
  - rate-source-label: `boxRateLabel` returns `3 box(es) × ₹150` for `CP_BOX` as for `CUSTOMER_BOX`.
- [ ] **Step 2: Run** `npx ng test --watch=false`. Expected: new specs fail.
- [ ] **Step 3: Implement**, copying `features/business-customer/customer-box-rates.ts` minus the customer and From pickers (one CP picker, then the same table, add/edit dialog, activate/deactivate, template download, preview/import). The Branch form field follows the existing Rate level field's look and admin-only enabling.
- [ ] **Step 4: Run** `npx ng test --watch=false` and `npx ng build`. Expected: all pass, build OK.
- [ ] **Step 5: Commit** `feat(frontend): CP rate type and CP Box Rates screen`.

### Task 6: Changelog and end-to-end check

**Files:**
- Modify: `MEMORY/CHANGELOG.md`

- [ ] **Step 1:** Add a newest-first entry "CP box rates" saying: CP Rate type Per Kg / Per Box, CP Box Rates screen + Excel, booking order, no fallback, `Backend restart needed (V204)`.
- [ ] **Step 2: Local e2e** on a throwaway stack (never the other sessions' ports: 3306/3377/3411, 6379/6377/6411, 8077, 4277): set a CP to Per Box, upload a sheet with Kolhapur 150 and Nagpur 350 (ODA 350), preview a 3-box booking to each → 450 and 1050 (+350 if the pin is ODA); a district with no rate is refused; a business customer at that CP still uses the customer's rates. Nothing is booked on prod.
- [ ] **Step 3:** Run the full backend suite, `npx ng test --watch=false` and `npx ng build`. Expected: all green.
- [ ] **Step 4: Commit** `docs: changelog for CP box rates`.

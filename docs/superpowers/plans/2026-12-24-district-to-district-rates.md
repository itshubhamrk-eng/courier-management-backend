# District to District Freight and CP Rate Level Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add district-to-district freight rates on their own screen, and a CP setting (Self / District, default Self) that lets a CP fall back to them where it has no own rate.

**Architecture:** New `district_to_district_freight` table inside the existing `districtfreight` module (entity, repository, service, controller, Excel import), sharing the weight-slab logic with District Level Freight. `branches` gains `rate_level` and `home_district_id`. `FreightCalculationServiceImpl` looks up own rates first, then district rates for District CPs. Angular gets a new feature folder mirroring `district-level-freight`, and two fields on the branch form.

**Tech Stack:** Spring Boot 3 / Java 21 / JPA / Flyway / MySQL; Angular 20 standalone components, signals, vitest via `ng test`.

**Spec:** `docs/superpowers/specs/2026-12-24-district-to-district-rates-design.md`

## Global Constraints

- Migration number: next free on `origin/main` (V200 at time of writing). Check `git ls-tree origin/main backend/src/main/resources/db/migration` before naming it.
- `rate_level` values exactly `SELF`, `DISTRICT`; DB default `'SELF'`; every existing branch ends as SELF.
- Rate level and Home district apply to `branch_type = 'CP'` only; other types are always SELF.
- Only COMPANY_ADMIN may change Rate level or Home district.
- Pricing order: TBB zone → own district → own state → (District CP with home district only) D2D district → D2D state → existing "No District Level Freight configuration…" error, wording unchanged.
- A SELF CP prices exactly as today. A CP's own rate is never overridden by a district rate.
- Six slabs and ODA exactly as District Level Freight (1–15, 16–50, 51–100, 101–1000, 1001–1500, 1501–2000 KG; ODA default 250).
- D2D READ: COMPANY_ADMIN, BRANCH_MANAGER. D2D WRITE (create/edit/delete/import): COMPANY_ADMIN.
- Commits: `git -c user.name="Softech" -c user.email="softech@Mac.lan" commit`, message ends `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`. Add a `MEMORY/CHANGELOG.md` entry (newest first, after "**Update this file at the end of every task.**") in the last task.
- Tests: backend `cd backend && mvn -q test -Djava.awt.headless=true` (single: `-Dtest=ClassName`); frontend from `frontend/`: `npx ng test --watch=false [--include=<path>]`, then `npx ng build`.

## Review Focus

1. A District CP whose home district has a D2D **state** row but the CP has its own **state** row — own state must win (own before D2D at every level). Test in Task 4.
2. A non-CP branch (HUB / BRANCH) saved with `rateLevel=DISTRICT` through the API — must be refused, never silently priced from district rates. Test in Task 3.
3. A District CP with no home district (e.g. district deleted later) — must price as Self, no crash. Test in Task 4.
4. Inactive D2D row (`status=INACTIVE`) — skipped exactly like an inactive own row. Test in Task 4.
5. Import with a From District name that matches no district, or a pair repeated in one file — row reported as error, nothing applied for that pair. Test in Task 2.

---

### Task 1: Data — D2D entity, shared slabs, branch fields, migration

**Files:**
- Create: `backend/src/main/resources/db/migration/V200__district_to_district_freight.sql`
- Create: `backend/src/main/java/com/courier/modules/districtfreight/domain/WeightSlabs.java`
- Create: `backend/src/main/java/com/courier/modules/districtfreight/domain/DistrictToDistrictFreight.java`
- Create: `backend/src/main/java/com/courier/modules/districtfreight/domain/DistrictToDistrictFreightRepository.java`
- Create: `backend/src/main/java/com/courier/modules/company/domain/BranchRateLevel.java`
- Modify: `backend/src/main/java/com/courier/modules/districtfreight/domain/DistrictLevelFreight.java` (`matchWeightSlab` delegates to `WeightSlabs`)
- Modify: `backend/src/main/java/com/courier/modules/company/domain/Branch.java`
- Test: `backend/src/test/java/com/courier/modules/districtfreight/domain/DistrictToDistrictFreightTest.java`

**Interfaces:**
- Produces: `enum BranchRateLevel { SELF, DISTRICT }`; `Branch.rateLevel` (default `SELF`), `Branch.homeDistrictId` (UUID, nullable).
- Produces: `WeightSlabs.match(BigDecimal weight, BigDecimal r1To15, r16To50, r51To100, r101To1000, r1001To1500, r1501To2000): Optional<DistrictLevelFreight.SlabMatch>` — moved verbatim from `DistrictLevelFreight.matchWeightSlab`.
- Produces: `DistrictToDistrictFreight` (fields `fromDistrictId`, `toDistrictId`, `toStateId`, the six `rate…` fields, `odaApplicable`, `odaCharge`, `status: DistrictFreightStatus`), methods `matchWeightSlab(BigDecimal)`, `isStateLevel()`, `level(): DistrictFreightLevel`.
- Produces repository methods: `findByCompanyIdAndFromDistrictIdAndToDistrictId(UUID, UUID, UUID): Optional<…>`, `findByCompanyIdAndFromDistrictIdAndToStateId(UUID, UUID, UUID): Optional<…>`, and `JpaSpecificationExecutor<DistrictToDistrictFreight>`.

- [ ] **Step 1: Write failing tests** — `DistrictToDistrictFreightTest`: `matchesSameSlabAsDistrictLevelFreight` (weight 20 → rate_16_to_50, label equal to the DistrictLevelFreight label for 20 KG); `stateRowReportsStateLevel` (toStateId set, toDistrictId null → `level()==STATE`); existing `DistrictLevelFreightTest` must still pass unchanged.
- [ ] **Step 2: Run** `mvn -q test -Dtest=DistrictToDistrictFreightTest,DistrictLevelFreightTest` — Expected: compile failure (class missing).
- [ ] **Step 3: Implement** the files above. Migration: create the table (columns as spec "Data", BINARY(16) ids, same audit/soft-delete/version columns and unique keys `uk_d2d_district (company_id, from_district_id, to_district_id)`, `uk_d2d_state (company_id, from_district_id, to_state_id)`); `ALTER TABLE branches ADD COLUMN rate_level VARCHAR(20) NOT NULL DEFAULT 'SELF', ADD COLUMN home_district_id BINARY(16) NULL`; insert menu row `district-to-district-freight` / "District to District Freight" / icon `alt_route` / route `/district-to-district-freight` / module `RATE_MASTER`, right after `district-level-freight` under its parent, and copy every `role_menu` row of `district-level-freight` to it — same pattern as `V195__menu_eway_bill_monitor.sql`.
- [ ] **Step 4: Run** the same tests — Expected: PASS. Then full backend suite — Expected: green.
- [ ] **Step 5: Commit** `feat(freight): district to district freight table and CP rate level fields`.

### Task 2: D2D service, API and Excel import

**Files:**
- Create in `backend/src/main/java/com/courier/modules/districtfreight/`: `application/DistrictToDistrictFreightService.java` (+`Impl`), `application/DistrictToDistrictFreightExcelImportService.java`, `api/DistrictToDistrictFreightController.java`, `api/dto/DistrictToDistrictFreightResponse.java`, `api/dto/SaveDistrictToDistrictFreightRequest.java`, `api/dto/DistrictToDistrictFreightSearchRequest.java`
- Test: `backend/src/test/java/com/courier/modules/districtfreight/application/DistrictToDistrictFreightServiceImplTest.java`, `…/DistrictToDistrictFreightExcelImportServiceTest.java`

**Interfaces:**
- Consumes: Task 1 entity/repository; `DistrictLookupPort` (`findDistrict`, `findDistricts`, `findDistrictByName`); the READ/WRITE `@PreAuthorize` constants used by `DistrictLevelFreightServiceImpl`.
- Produces REST under `/api/v1/district-to-district-freight`: `GET` (search: `fromDistrictId`, `toDistrictId`, `toStateId`, `status`, `q`, paging) · `GET /{id}` · `POST` · `PUT /{id}` · `DELETE /{id}` (soft) · `POST /import/preview` · `POST /import` (multipart `file`). Request body: `fromDistrictId` (required), exactly one of `toDistrictId`/`toStateId`, `rate1To15…rate1501To2000` (≥0, required), `odaApplicable`, `odaCharge`, `status`. Response adds `fromDistrictName`, `toDistrictName`, `toStateName`, `level`. Import responses reuse `ImportSummaryResponse` / `ImportRowResult`.

- [ ] **Step 1: Write failing tests** — service: `createRefusesBothDistrictAndState`, `createRefusesNeither`, `createRefusesDuplicatePair` (message names both districts), `updateKeepsPairUniqueness`, `deleteSoftDeletes`. Import: `upsertsExistingPair`, `pairRepeatedInFileIsErrorAndNotApplied`, `unknownFromDistrictIsRowError`, `blankAndNoteRowsIgnored` (same row-selection rule as `DistrictLevelFreightExcelImportService`; first column = From District, second = To District).
- [ ] **Step 2: Run** `mvn -q test -Dtest='DistrictToDistrict*Test'` — Expected: FAIL (classes missing).
- [ ] **Step 3: Implement** service, controller, DTOs, import. Import: follow `DistrictLevelFreightExcelImportService` structure; From District resolved by `findDistrictByName`; To column tries district name, then state name (STATE row).
- [ ] **Step 4: Run** same tests, then full backend suite — Expected: green.
- [ ] **Step 5: Commit** `feat(freight): district to district freight API and import`.

### Task 3: Branch Rate level and Home district (backend)

**Files:**
- Modify: `backend/src/main/java/com/courier/modules/company/api/dto/CreateBranchRequest.java`, `UpdateBranchRequest.java`, `BranchResponse.java`, the branch mapper, `backend/src/main/java/com/courier/modules/company/application/BranchServiceImpl.java`
- Modify: `backend/src/main/java/com/courier/modules/districtfreight/domain/BranchLookupPort.java` (`BranchRef`) and `backend/src/main/java/com/courier/modules/company/infrastructure/CompanyDistrictFreightBranchDirectory.java`
- Test: the existing `BranchServiceImplTest` (add cases)

**Interfaces:**
- Produces: request/response fields `rateLevel: BranchRateLevel` (nullable on request = keep / SELF on create), `homeDistrictId: UUID`, response also `homeDistrictName`.
- Produces: `BranchRef(UUID branchId, String branchCode, String branchName, boolean active, String branchType, BranchRateLevel rateLevel, UUID homeDistrictId)` — update every `new BranchRef(` call site (adapter and tests).

- [ ] **Step 1: Write failing tests** — `nonAdminCannotChangeRateLevel` (BRANCH_MANAGER sending a different `rateLevel` → `BusinessRuleException`/403, field unchanged; same for `homeDistrictId`); `districtNeedsHomeDistrict` (CP, DISTRICT, no home district → refused, message "Choose the home district first."); `nonCpCannotBeDistrict` (HUB + DISTRICT → refused); `createDefaultsToSelf`; `unknownHomeDistrictRefused`.
- [ ] **Step 2: Run** `mvn -q test -Dtest=BranchServiceImplTest` — Expected: FAIL.
- [ ] **Step 3: Implement.** Validation lives in `BranchServiceImpl` create/update; the admin check uses the same role helper the service already uses for COMPANY_ADMIN-only branch fields (find it in that class; if none, `SecurityUtils`/`Roles` as used by `@PreAuthorize(COMPANY_ADMIN_ONLY …)`). Home district validated through the district master repository/port the company module already uses for districts.
- [ ] **Step 4: Run** same test, then full backend suite — Expected: green.
- [ ] **Step 5: Commit** `feat(branch): CP rate level and home district`.

### Task 4: Pricing order

**Files:**
- Create: `backend/src/main/java/com/courier/modules/districtfreight/domain/FreightRateSource.java`
- Modify: `backend/src/main/java/com/courier/modules/districtfreight/application/FreightCalculationResult.java`, `FreightCalculationServiceImpl.java`, `api/dto/FreightCalculationResponse.java` and its mapper
- Test: `backend/src/test/java/com/courier/modules/districtfreight/application/FreightCalculationServiceImplTest.java` (add `@Mock DistrictToDistrictFreightRepository d2dRepository`)

**Interfaces:**
- Consumes: Task 1 repository, Task 3 `BranchRef.rateLevel/homeDistrictId/branchType`.
- Produces: `enum FreightRateSource { STATION_DISTRICT, STATION_STATE, DISTRICT_DISTRICT, DISTRICT_STATE, CUSTOMER_ZONE, MANUAL }`; `FreightCalculationResult` gains last component `FreightRateSource rateSource` (keep the existing shorter constructors compiling by defaulting it); response JSON gains `rateSource` and, for D2D, `fromDistrictName`.

- [ ] **Step 1: Write failing tests** —
  - `selfCpIgnoresDistrictRates` (SELF CP, D2D row exists, no own row → existing error message, unchanged);
  - `districtCpUsesOwnDistrictRateFirst` (own district row + D2D district row → own; `rateSource=STATION_DISTRICT`);
  - `districtCpOwnStateBeatsDistrictStateRate` (own state + D2D state → own, `STATION_STATE`) — Review Focus 1;
  - `districtCpFallsBackToDistrictDistrictRate` (no own rows → D2D district, `DISTRICT_DISTRICT`, total = weight × slab rate + ODA);
  - `districtCpFallsBackToDistrictStateRate` (`DISTRICT_STATE`);
  - `inactiveDistrictRateSkipped` — Review Focus 4;
  - `districtCpWithoutHomeDistrictPricesAsSelf` — Review Focus 3;
  - `nonCpBranchMarkedDistrictPricesAsSelf` (defence in depth for Review Focus 2);
  - `customerZoneStillWins`;
  - `manualRateTakesOdaFromDistrictRateWhenNoOwnLane` (District CP, `calculateManual`, ODA = D2D row's 250 on an ODA pincode).
- [ ] **Step 2: Run** `mvn -q test -Dtest=FreightCalculationServiceImplTest` — Expected: new tests FAIL, old ones PASS.
- [ ] **Step 3: Implement** a private `Optional<PricedRow> findRate(companyId, branch, coverage)` used by both `calculate` and `calculateManual`, returning the matched row's slab-rates/ODA view plus its `FreightRateSource`, in the Global Constraints order. District step only when `"CP".equals(branch.branchType()) && branch.rateLevel()==DISTRICT && branch.homeDistrictId()!=null`.
- [ ] **Step 4: Run** same test, then full backend suite — Expected: green.
- [ ] **Step 5: Commit** `feat(freight): CPs on District rate level fall back to district rates`.

### Task 5: Frontend — District to District Freight screen

**Files:**
- Create: `frontend/src/app/core/models/district-to-district-freight.model.ts`
- Create folder `frontend/src/app/features/district-to-district-freight/`: `d2d-freight.service.ts`, `d2d-freight-list.ts`, `d2d-freight-create.ts`, `d2d-freight-edit.ts`, `components/d2d-freight-form.ts` (+`.spec.ts`), `components/d2d-freight-import-dialog.ts` (+`.spec.ts`)
- Modify: `frontend/src/app/app.routes.ts` (routes `district-to-district-freight`, `/new`, `/:id/edit`; list roles `RATE_READERS`, create/edit `[AppRole.COMPANY_ADMIN]`), `frontend/src/app/core/navigation/navigation.config.ts` (leaf after `district-level-freight`, same roles), `navigation.config.spec.ts`

**Interfaces:**
- Consumes: Task 2 REST; `MasterDataService.options('districts')` / `masterOptionsScoped`; `WEIGHT_SLABS` from `district-level-freight.model.ts`.
- Produces: `D2dFreightService` with `list(params)`, `get(id)`, `create(body)`, `update(id, body)`, `remove(id)`, `importPreview(file)`, `import(file)`.

- [ ] **Step 1: Write failing tests** — form: `needsFromDistrict`, `needsExactlyOneOfToDistrictOrState` (Level toggle District/State like `district-freight-form`), `slabsMustBeZeroOrMore`, `emitsRequestShape` (exact keys of `SaveDistrictToDistrictFreightRequest`); import dialog: `showsRowErrorsFromPreview`; nav spec: `district-to-district-freight` sits right after `district-level-freight`.
- [ ] **Step 2: Run** `npx ng test --watch=false --include=src/app/features/district-to-district-freight` — Expected: FAIL.
- [ ] **Step 3: Implement**, following the matching `district-level-freight` component for layout and styling (list columns per spec: From District, To, six slabs, ODA, status; filters From District, To District/State, status, search).
- [ ] **Step 4: Run** same, then the full frontend suite and `npx ng build` — Expected: green.
- [ ] **Step 5: Commit** `feat(freight-ui): District to District Freight screen`.

### Task 6: Frontend — branch form fields and booking preview label

**Files:**
- Modify: `frontend/src/app/features/branch/components/branch-form.ts` (+`branch-form.spec.ts`), `branch-view.ts`, the branch model in `frontend/src/app/core/models/`
- Modify: the freight preview text on booking screens that shows the matched rate (find where `FreightCalculationResponse.rateLevel` is displayed; add the `rateSource` label there)
- Modify: `MEMORY/CHANGELOG.md`

**Interfaces:**
- Consumes: Task 3 fields `rateLevel`, `homeDistrictId`, `homeDistrictName`; Task 4 `rateSource`, `fromDistrictName`.

- [ ] **Step 1: Write failing tests** — branch form: `rateFieldsOnlyForCp` (hidden for HUB/BRANCH); `rateFieldsReadOnlyForNonAdmin`; `defaultsToSelf`; `districtNeedsHomeDistrict` (shows "Choose the home district first", submit blocked); `prefillsHomeDistrictFromPincode` (empty home district + pincode lookup via `MasterDataService.lookupPincodeArea` returning a district → field set; an already chosen district is not overwritten). Preview: `showsDistrictRateLabel` ("District rate: Pune → Nagpur" for `DISTRICT_DISTRICT`).
- [ ] **Step 2: Run** the two specs — Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** full frontend suite, `npx ng build`, full backend suite — Expected: all green.
- [ ] **Step 5: Commit** `feat(branch-ui): CP rate level and home district`, with the CHANGELOG entry.

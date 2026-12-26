# Box Rates From District Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: superpowers:subagent-driven-development. Steps use checkbox (`- [ ]`) syntax.

**Goal:** Customer box rates become From district -> To district; the page picks a From district before upload; booking uses the booking branch's district as From.

**Architecture:** Add `from_district_id` to `customer_box_rates` (V202). Everything keyed by customer+district becomes customer+fromDistrict+toDistrict (existing `district_id` column stays and means To district). `BranchLookupPort.BranchRef` gains the branch's postal code so `FreightCalculationServiceImpl` can resolve the From district (home district, else postal code via `PincodeCoverageLookupPort`).

**Tech Stack:** Spring Boot, Flyway/MySQL, Apache POI, Angular 20.

**Spec:** `docs/superpowers/specs/2026-12-26-customer-rate-per-box-design.md` (see "Addendum 2026-12-26").

## Global Constraints
- Migration `V202__customer_box_rate_from_district.sql`: `ALTER TABLE customer_box_rates ADD COLUMN from_district_id BINARY(16) NULL`, replace the lookup index with `(company_id, customer_id, from_district_id, district_id)`. Existing rows keep NULL.
- Rows with NULL from district never price and are listed as "From: not set".
- Exact copy:
  - `No box rate for <customer> from <from district> to <to district>. Add it under Customer Box Rates before booking.`
  - `Branch <branch code> has no district. Set its pincode before booking per-box customers.`
  - duplicate: `<to district> already has a box rate from <from district> for this customer.`
  - conflict (upload): unchanged wording.
- From district of a booking = branch `homeDistrictId` if not null, else district of branch `postalCode` via `PincodeCoverageLookupPort.findByPincode`.
- All other rules (permissions, ODA, money scale, one live row guard under concurrency, upload never deletes, per-district retry) unchanged, now per customer + From + To.
- Commits: `git -c user.name="Softech" -c user.email="softech@Mac.lan" commit`, trailer `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`. CHANGELOG entry in Task 2.

## Review Focus
1. Concurrency guard and `findByCustomerAndDistrict`/`lockByCustomerAndDistrict` must include From district — two From districts to the same To district are two valid rows.
2. A branch with both homeDistrictId and postal code: homeDistrictId wins.
3. Upload preview/import must reject a missing or unknown From district before reading rows.
4. Legacy NULL-from rows must not be matched by a NULL from district (SQL `= NULL` never matches; guard in Java too).
5. The booking edit/recalculate paths use the booking branch of the shipment, not the user's current branch.

---

### Task 1: Backend — From district on rates, upload and booking

**Files:** Create `V202__customer_box_rate_from_district.sql`. Modify `customerpricing/domain/CustomerBoxRate.java`, `CustomerBoxRateRepository.java`, `application/CustomerBoxRateService.java` (+Impl), `CustomerBoxRateExcelImportService.java`, `api/CustomerBoxRateController.java`, `api/CustomerBoxRateDtos.java`, `infrastructure/CustomerBoxRateDirectory.java`; `districtfreight/domain/CustomerBoxRateLookupPort.java`, `BranchLookupPort.java` (add `String postalCode` to `BranchRef`, keep old constructor), `company/infrastructure/CompanyDistrictFreightBranchDirectory.java`, `districtfreight/application/FreightCalculationServiceImpl.java`. Tests: the existing test classes of each.

**Interfaces:**
- `SaveCommand` gains `UUID fromDistrictId` (required, validated like districtId); `View` gains `fromDistrictId, fromDistrictName` (null name when not set).
- Repository: `findActive(companyId, customerId, fromDistrictId, toDistrictId)`, `findByCustomerAndDistricts(companyId, customerId, fromDistrictId, toDistrictId)`, lock method likewise.
- `CustomerBoxRateService.list(UUID customerId, UUID fromDistrictId /* nullable = all */)`.
- REST: `GET ?customerId=&fromDistrictId=`; POST/PUT bodies carry `fromDistrictId`; `POST /import/preview` and `/import` take request param `fromDistrictId` (required).
- `ImportResult` unchanged; import groups by To district within the chosen From district.
- Port: `findActive(UUID companyId, UUID customerId, UUID fromDistrictId, UUID toDistrictId)`.

- [ ] Failing tests:
  - service: `sameToDistrictFromTwoFromDistrictsIsAllowed`; `duplicateFromAndToRefused` (exact copy); `createRequiresFromDistrict`; `listFiltersByFromDistrict`; `legacyRowWithoutFromIsListedButNotDuplicateOfNew`.
  - import: `importSavesUnderChosenFromDistrict`; `previewRejectsUnknownFromDistrict` ("From district is not on file."); `reuploadForOtherFromDistrictDoesNotTouchFirst`.
  - freight: `perBoxUsesBranchHomeDistrictAsFrom`; `perBoxFallsBackToBranchPincodeDistrict`; `homeDistrictWinsOverPincode`; `branchWithoutDistrictRefuses` (exact copy); `noRateForPairRefusesNamingBothDistricts` (exact copy); `legacyNullFromRowNeverPrices`.
  - repository test (env-gated, like CustomerBoxRateRepositoryTest): two rows same To, different From, both found by their own From.
- [ ] Run each class — compile failure / FAIL.
- [ ] Implement; run classes — PASS; full backend `mvn -q test -Djava.awt.headless=true` — exit 0.
- [ ] Commit `feat(customer-box-rates): rates from a district to a district`.

### Task 2: Frontend — pick From district, then upload

**Files:** `frontend/src/app/core/models/customer-box-rate.model.ts`, `features/business-customer/customer-box-rate.service.ts`, `customer-box-rates.ts` (+spec), `MEMORY/CHANGELOG.md`.

**Interfaces:** consumes Task 1 REST shapes (read the DTOs for names).

Page: after the customer picker, a **From district** picker (same district picker the add form uses, state then district). Upload Excel and Add Rate are disabled until both are picked (hint: "Pick the From district first."). The table lists rows for the picked From district (columns From district, To district, State, Rate per box, ODA, ODA charge, Status); with no From picked it lists all rows of the customer including "From: not set" ones. Add/edit form From district = the picked one (shown, not editable). Upload/preview/import send `fromDistrictId`; preview header shows "From <district>".

- [ ] Failing specs: `upload and add disabled until From district picked`; `list requests rows for picked From district`; `preview sends fromDistrictId`; `add form saves with picked From district`; `legacy row shows From: not set`.
- [ ] Run spec — FAIL. Implement. Run — PASS. Full `npx ng test --watch=false` and `npx ng build` — pass.
- [ ] CHANGELOG entry (newest first): "Customer box rates are now From district -> To district: pick the customer and the From district on Box Rates, then upload the sheet; booking uses the booking branch's district (home district, else its pincode's district)."
- [ ] Commit `feat(frontend): box rates from a district, pick From district before upload`.

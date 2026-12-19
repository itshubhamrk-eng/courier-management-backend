# Parent Customer Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Let a business customer have one parent business customer, set from either side, and filter the customer list plus eight shipment and customer reports by parent (the parent and all its children).

**Architecture:**
- `customers.parent_customer_id` is a self-reference.
- The group (parent id plus child ids) is resolved by `CustomerService.groupIds(parentId)` when a report runs.
- Shipment search turns that list into `businessCustomerId IN (...)`. No shipment column, no rate change.
- The frontend gets one shared `app-parent-customer-picker`, used by every report filter and the customer filter.

**Tech Stack:** Java 21, Spring Boot 3, JPA Specifications, Flyway (MySQL 8), Angular signals, Vitest; backend tests are JUnit 5 + Mockito (`mvn -q -o test`).

**Spec:** `docs/superpowers/specs/2026-12-19-parent-customer-design.md`

## Global Constraints

- No rate changes. Nothing under `customerpricing`, `districtfreight` or booking pricing reads the parent.
- Only BUSINESS customers can be a parent or a child. One level only, and at most one parent per customer.
- Parent and child are in the same company (lookups go through `CompanyContext`, like every customer lookup).
- Branch / money reports get no parent filter: DRS, THC, Commission, Finance, Vendor Audit, Branch Report.
- Branch scoping is unchanged: a branch user's reports stay limited to their own branch. The parent filter narrows further.
- Branch `feat/parent-customer` from `main` (a63416b). Migration is **V183**.
  - The unmerged E-Way Bill branches also use V183–V190 and must be renumbered after this merges.
  - Say so in the final report.
- Refusal messages (exact):
  - `"Only a business customer can have a parent."`
  - `"Only a business customer can be a parent."`
  - `"A customer cannot be its own parent."`
  - `"<child name> already has child customers, so it cannot be given a parent."`
  - `"<parent name> already has a parent, so it cannot have child customers."`
  - `"Remove this customer's parent or child links before making it an individual."`
- Commit messages end with `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.

## Review Focus

1. A parent with **no children** is picked in a report: its own shipments must still show (the group is `[parentId]`, never empty).
2. A **parent id from another company**, or a deleted one, is passed to a report: no error, just no rows.
3. The add-children dialog includes a customer that **already has a different parent**: the UI confirms, and the server moves it (one save, no duplicate link).
4. A **soft-deleted parent** must not keep children pointing at it: deleting clears the children's `parentCustomerId`. Check whether the customer module has a delete path; if it has none, there is nothing to do here.
5. A **branch user** on the Booking report with a parent picked still sees only their own branch's shipments.

Tests for 1, 2, 3 and 5 are named in Tasks 2 and 3.

---

### Task 1: Parent link on the customer (DB, entity, rules, API)

**Files:**
- Create: `backend/src/main/resources/db/migration/V183__customer_parent.sql`
- Modify:
  - `backend/src/main/java/com/courier/modules/customer/domain/Customer.java`
  - `.../customer/domain/CustomerRepository.java`
  - `.../customer/application/CustomerService.java`
  - `CustomerServiceImpl.java`
  - `command/CreateCustomerCommand.java`
  - `command/UpdateCustomerCommand.java`
  - `.../customer/api/dto/CreateCustomerRequest.java`
  - `UpdateCustomerRequest.java`
  - `CustomerResponse.java`
  - `CustomerSummaryResponse.java`
  - `CustomerMapper.java`
  - `CustomerController.java`
- Test: `backend/src/test/java/com/courier/modules/customer/application/CustomerParentLinkTest.java`

**Interfaces:**
- Produces:
  - `Customer.parentCustomerId: UUID` (getter and setter).
  - `CustomerService.children(UUID parentId): List<Customer>`.
  - `CustomerService.addChildren(UUID parentId, List<UUID> childIds): List<Customer>` (all or none, `@Transactional`).
  - `CustomerService.removeChild(UUID parentId, UUID childId): void`.
  - `CustomerService.groupIds(UUID parentId): List<UUID>`: the parent itself plus its children; an unknown id gives `List.of(parentId)`.
  - `CustomerService.parentIds(): List<Customer>`: every customer that has at least one child, for the pickers.
  - REST:
    - `GET /api/v1/customers/{id}/children`
    - `POST /api/v1/customers/{id}/children` with body `{ "childIds": [...] }`
    - `DELETE /api/v1/customers/{id}/children/{childId}`
    - `GET /api/v1/customers/parents`
  - `GET /api/v1/customers?parentCustomerId=` filters to that group.
  - `CustomerResponse` gains `parentCustomerId`, `parentCustomerName` and `childCount`. `CustomerSummaryResponse` gains `parentCustomerId` and `parentCustomerName`.

- [ ] **Step 1: Migration V183.**
  - `ALTER TABLE customers ADD COLUMN parent_customer_id BINARY(16) NULL`.
  - `ADD KEY idx_customers_parent (company_id, parent_customer_id)`.
  - `ADD CONSTRAINT fk_customers_parent FOREIGN KEY (parent_customer_id) REFERENCES customers (id) ON DELETE RESTRICT`.
- [ ] **Step 2: Write the failing tests** in `CustomerParentLinkTest`, using the mocked-repository style of the existing `CustomerServiceImplTest`:
  - `createWithParentLinksBusinessCustomers()`: the saved child has `parentCustomerId == parent.id`.
  - `individualCannotHaveParent()`: throws with `"Only a business customer can have a parent."`.
  - `individualCannotBeParent()`: `"Only a business customer can be a parent."`.
  - `selfParentRefused()`: `"A customer cannot be its own parent."`.
  - `childWithChildrenCannotGetParent()`.
  - `parentWithParentCannotHaveChildren()`: uses the exact messages from Global Constraints.
  - `addChildrenMovesFromOtherParentAndIsAllOrNone()`: three ids, the third an INDIVIDUAL. It throws, and none of the three is saved. With three valid ids, all have the new parent, including one that had another parent.
  - `removeChildClearsLink()`. Removing a customer that isn't this parent's child throws `NotFound`.
  - `groupIdsIncludesParentEvenWithoutChildren()`: returns `[parentId]` (Review Focus 1).
  - `groupIdsForUnknownIdIsJustThatId()`: Review Focus 2.
  - `cannotTurnIndividualWhileLinked()`.
  - `updateWithNullParentUnlinks()`.
- [ ] **Step 3: Run the tests and see them fail.** `cd backend && mvn -q -o test -Dtest=CustomerParentLinkTest`. Expected: compile failure, because the symbols don't exist yet.
- [ ] **Step 4: Implement.**
  - Repository: `findAllByParentCustomerId(UUID)`, `countByParentCustomerId(UUID)`, `existsByParentCustomerId(UUID)`, and `@Query` distinct parents `findAllParents()`.
  - Command and request records gain a trailing `UUID parentCustomerId`. Keep the old constructors, delegating with `null`, so existing callers and the Excel import compile.
  - Update semantics: the request value replaces the link, and null clears it.
  - All rule checks go in one private `validateLink(Customer child, Customer parent)` in `CustomerServiceImpl`, used by create, update and addChildren.
  - Look parents up through the existing company-scoped `getById`.
  - `@PreAuthorize` and the audit entry: the same as `update`.
- [ ] **Step 5: Run the tests and see them pass.** Run `mvn -q -o test -Dtest='Customer*'`. Expected: all green.
- [ ] **Step 6: Commit.** `feat(customer): parent customer link for business customers`.

### Task 2: Parent filter on customer search and shipment search

**Files:**
- Modify:
  - `.../customer/domain/CustomerCriteria.java`, `CustomerSpecifications.java`
  - `.../customer/api/dto/CustomerSearchRequest.java`, `CustomerMapper.toCriteria`
  - `.../shipment/domain/ShipmentCriteria.java`, `ShipmentSpecifications.java`
  - `.../shipment/api/dto/ShipmentSearchRequest.java`, `ShipmentMapper.toCriteria`
  - `.../shipment/application/ShipmentServiceImpl.java` (`buildSpecification`, `bulkTrack`)
  - `.../shipment/api/dto/BulkTrackRequest.java`, `ShipmentController.bulkTrack`
  - `.../shipment/application/ShipmentShortageReportService.java` and its repository `report(...)` query
  - `ShipmentShortageReportController.java`
- Test:
  - `backend/src/test/java/com/courier/modules/shipment/domain/ShipmentSpecificationsParentTest.java`
  - additions to the existing `ShipmentShortageReportServiceTest` and `CustomerSpecifications` tests (or their nearest equivalents)

**Interfaces:**
- Consumes: `CustomerService.groupIds(UUID)` from Task 1.
- Produces:
  - `ShipmentCriteria` gains a trailing `List<UUID> businessCustomerIds`. Null means no constraint; an empty list means no rows.
  - `CustomerCriteria` gains a trailing `UUID parentCustomerId`.
  - Both keep their current shorter constructors.
  - HTTP parameter `parentCustomerId` on `GET /shipments`, `/shipments/summary`, `/shipments/commission-summary` (harmless) and `GET /reports/short-shipments`, and a `parentCustomerId` field on the bulk-track body.

- [ ] **Step 1: Write the failing tests.**
  - `ShipmentSpecificationsParentTest.businessCustomerIdsBecomesInPredicate()`: a mocked CriteriaBuilder or root, following the existing Specifications test style; asserts `root.get("businessCustomerId").in(ids)`.
  - `emptyListMatchesNothing()`.
  - The shortage report service passes the group to the repository.
  - Bulk track with a parent marks shipments outside the group as not found.
  - `branchUserStillScopedWithParent()`: the `buildSpecification` result still carries the branch scope (Review Focus 5). Use the existing ShipmentServiceImpl search test setup.
- [ ] **Step 2: Run them and see them fail.**
- [ ] **Step 3: Implement.**
  - The mappers resolve `parentCustomerId` to `customerService.groupIds(id)`. `ShipmentMapper` already lives in the shipment module, so inject `CustomerService` there, or resolve it in the controller before mapping, whichever matches how `ShipmentMapper` gets its other collaborators.
  - Customer search: `id = parent OR parentCustomerId = parent`.
  - The shortage repository query gains `AND (:customerIds IS NULL OR s.business_customer_id IN (:customerIds))`. Follow the query's existing native or JPQL style. If the query is native and binding a null list is awkward, pass a flag parameter.
- [ ] **Step 4: Run all backend tests.** `cd backend && mvn -q -o test`. Expected: exit 0, about 1985+ tests, 0 failures.
- [ ] **Step 5: Commit.** `feat(reports): filter shipment and customer search by parent customer`.

### Task 3: Frontend: customer form, child customers section, customer filter

**Files:**
- Modify:
  - `frontend/src/app/core/models/customer.model.ts`
  - `features/customer/customer.service.ts`
  - the business-customer form used by `customer-create.ts` and `customer-edit.ts` (under `features/customer/components/`)
  - `customer-view.ts`
  - the customer filter component (`app-customer-filter`)
- Create:
  - `frontend/src/app/shared/components/parent-customer-picker/parent-customer-picker.ts`
  - `features/customer/components/add-child-customers-dialog.ts`
- Test:
  - `features/customer/customer.service.spec.ts` (additions)
  - `frontend/src/app/shared/components/parent-customer-picker/parent-customer-picker.spec.ts`

**Interfaces:**
- Consumes: the REST endpoints from Task 1.
- Produces:
  - `CustomerService.children(id)`, `addChildren(id, childIds: string[])`, `removeChild(id, childId)` and `parents()`.
  - `<app-parent-customer-picker [value]="id" (valueChange)="...">`: an `app-select` over `parents()`, with an "All customers" empty option. Tasks 4 and 5 reuse it.
  - `CustomerSearchRequest.parentCustomerId?: string`.

- [ ] **Step 1: Write the failing specs.**
  - Service:
    - `addChildren` POSTs `{ childIds }` to `/customers/{id}/children`;
    - `removeChild` DELETEs;
    - `parents()` GETs `/customers/parents`.
  - Picker:
    - emits `undefined` for "All customers";
    - emits the id when one is picked;
    - lists names returned by `parents()`.
- [ ] **Step 2: Run them and see them fail.** `cd frontend && npx ng test --watch=false`.
- [ ] **Step 3: Implement.**
  - Form: a "Parent customer" `app-autocomplete` over business-customer search, shown only when the customer type is BUSINESS. Clearing it sends null.
  - View page: a "Child customers" card, shown for a BUSINESS customer with no parent. It lists children (name, code, a link to their page, a Remove button) and has an "Add child customers" button.
  - Dialog:
    - a searchable checkbox list of BUSINESS customers, leaving out this customer, its current children, and customers that have children;
    - when the ticks include customers that already have another parent, a confirm step that names them: "Move N customers from their current parent?";
    - Save sends one `addChildren` call.
  - Customer filter: add the picker.
- [ ] **Step 4: Run all frontend specs and the build.** `npx ng test --watch=false`, then `npx ng build --configuration development`. Expected: all pass, and no new errors in touched files.
- [ ] **Step 5: Commit.** `feat(customer-ui): parent customer picker, child customers section`.

### Task 4: Frontend: parent filter on the eight reports

**Files:**
- Modify:
  - `frontend/src/app/core/models/shipment.model.ts` (`ShipmentSearchRequest.parentCustomerId?: string`)
  - `features/shipment/components/shipment-filter.ts` (adds the picker; covers the Booking, Delivery and Shipment Summary reports and the shipment list)
  - in `features/reports/`:
    - `cancelled-orders-report.ts`
    - `shipment-exception-report.ts`
    - `short-shipment-report.ts`
    - `bulk-tracking-report.ts`
    - `customer-report.ts`
  - `features/shipment/shipment.service.ts` (`bulkTrack(numbers, parentCustomerId?)`)
- Test: additions to the existing `short-shipment.util.spec.ts`, or a small spec for any query-building helper touched; picker specs from Task 3 cover the component.

**Interfaces:**
- Consumes: `app-parent-customer-picker` (Task 3) and the HTTP parameters (Task 2).

- [ ] **Step 1: Write a failing spec.** It asserts that the shipment filter's emitted request carries `parentCustomerId` when picked, and leaves it out when "All customers" is picked.
- [ ] **Step 2: Run it and see it fail.**
- [ ] **Step 3: Implement.**
  - Each report puts the picker next to its date and branch fields and adds `parentCustomerId` to `filterRequest()` / `buildQuery()`.
  - Exports reuse `buildQuery(ALL_ROWS)`, so they inherit the filter. Check that each report's export goes through that path.
  - Customer Report: its tile counts (`total`, `active`, etc.) also pass `parentCustomerId`.
- [ ] **Step 4: Run all frontend specs and the build.** Expected: green, and the build is clean for touched files.
- [ ] **Step 5: Commit.** `feat(reports-ui): parent customer filter on shipment and customer reports`.

### Task 5: Local end-to-end run on MySQL `courier_test`

- [ ] **Step 1: The user creates the database and user.** I give the one-line command; the user runs it with a `!` prefix:
  `mysql -u root -p -e "CREATE DATABASE courier_test CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci; CREATE USER 'courier_test'@'localhost' IDENTIFIED BY '<pick one>'; GRANT ALL ON courier_test.* TO 'courier_test'@'localhost';"`.
  The password is passed only as the environment variable `DB_PASSWORD` for the run. It is never written to a file.
- [ ] **Step 2: Boot the backend.**
  `DB_NAME=courier_test DB_USERNAME=courier_test DB_PASSWORD=… mvn -o spring-boot:run -Dspring-boot.run.profiles=local`, run in the background.
  Expected: Flyway applies V1..V183 and the app logs `Started CourierApplication`.
- [ ] **Step 3: Exercise the API** with curl as a seeded or created company admin (use the local seed / bootstrap user if the project has one; otherwise create one through the platform onboarding API):
  - create three business customers and one individual;
  - `POST .../children` with two of them;
  - a list filtered by `parentCustomerId` returns three;
  - adding the individual returns 400 with `"Only a business customer can be a parent."` or `"... can have a parent."`;
  - book one shipment for a child; `GET /shipments?parentCustomerId=` returns it, and the same call for another parent doesn't.
- [ ] **Step 4: Frontend smoke test.** Run `ng serve` against the local backend, open the customer view, Booking report and Short Shipment report, and check that the picker and filters work, using the `run` skill or a browser.
- [ ] **Step 5: Stop only the processes this run started.** Report the results, including anything that failed.

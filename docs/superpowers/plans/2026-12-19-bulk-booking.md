# Bulk Shipment Booking from Excel — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Operators upload an `.xlsx` of shipments (TBB-customer or cash mode), fix problems in an editable table, and book every ready row, each row on its own.

**Architecture:** New backend package `com.courier.modules.shipment.application.bulk` parses the file (Apache POI), turns each row into the same `CreateShipmentCommand` Quick Booking sends, checks it with the existing `ShipmentService.preview`, and books with the existing `ShipmentService.create` — one call (so one transaction) per row. A new Angular page `shipments/bulk` holds the rows in the browser, edits cells, re-validates changed rows, and books in chunks of 50.

**Tech Stack:** Java 21, Spring Boot 3, Apache POI (`poi-ooxml`, already in `backend/pom.xml`), JUnit 5 + Mockito; Angular (signals, standalone components), Vitest.

**Spec:** `docs/superpowers/specs/2026-12-19-bulk-booking-design.md`

## Global Constraints

- No rate changes; no new booking rules. Bulk never accepts a row single booking would refuse — all checks go through `ShipmentService.preview` / `create`.
- Per-row booking: one row failing never rolls back another. `BulkBookingService` itself is NOT `@Transactional`.
- `.xlsx` only. Max 500 data rows, max 5 MB per file. `book` takes at most 50 rows per call.
- Uploaded file parsed in memory, never stored.
- Tenancy: `CompanyContext.requireCompanyId()`; customer loaded within company; masters via `findByCodeWithinCompany` / company-scoped queries.
- Permission (Ruling, see below): screen and API gated by the Quick Booking tick — `@PreAuthorize("@ticks.can('quick-booking', 'CREATE')")`; route `tick: { menu: 'quick-booking', action: 'CREATE' }`.
- Header matching ignores case, spaces and column order; unknown columns ignored.
- Commit messages end with `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.
- Commands: backend `cd backend && mvn -q -o test -Dtest=<Class>`; frontend `cd frontend && npx ng test --watch=false --include <spec path>`; build `npx ng build --configuration development`.

## Rulings made while planning

- **Permission:** spec said "own menu tick `bulk-booking`". Shipment menus are tick-switched (`SwitchedMenus`, `V178__shipment_tick_seed.sql`); a new switched menu needs ticks seeded for every role and user, and an unseeded one hides the page from custom roles. Ruling: Bulk Booking uses the Quick Booking tick (anyone who can Quick Book can Bulk Book) and gets a sidebar entry shown under that same tick. Cost if wrong: an admin cannot allow Quick Booking but deny Bulk Booking; a later migration can split it.
- **E-Way Bill above threshold:** spec said "E-Way Bill No required". Quick Booking (`quickGstReason`) accepts either a 12-digit E-Way Bill No, or invoice no + invoice date + HSN (4/6/8 digits) so the bill can be generated later. Ruling: bulk uses Quick Booking's rule, per the "same rules as single booking" constraint. Cost if wrong: rows above threshold book without a bill number, like Quick Booking already allows.
- **TBB sender GSTIN:** blank Sender GSTIN in TBB mode defaults to the customer's `gstNumber`.

## Review Focus

1. Booking the same rows twice (double click on Book, re-click after partial failure) — booked rows must never be sent again. Test in Task 6 (`bookableRows` excludes booked; Book disabled while in flight).
2. Excel cells typed as numbers/dates (pincode `411001` as numeric, phone as `9.87E+09`, date as a date cell) — must read as the text the user sees. Test in Task 1.
3. Blank trailing rows and rows of only spaces in the file — ignored, not reported as errors. Test in Task 1.
4. Cash wallet running out mid-batch — later rows fail with the wallet message, earlier rows stay booked. Test in Task 3.
5. Unknown service type / area name typed by hand — a cell error naming the column, not a 500. Test in Task 2.

---

### Task 1: Excel columns, template and parser

**Files:**
- Create: `backend/src/main/java/com/courier/modules/shipment/application/bulk/BulkMode.java`
- Create: `backend/src/main/java/com/courier/modules/shipment/application/bulk/BulkColumn.java`
- Create: `backend/src/main/java/com/courier/modules/shipment/application/bulk/BulkRow.java`
- Create: `backend/src/main/java/com/courier/modules/shipment/application/bulk/BulkBookingExcel.java`
- Test: `backend/src/test/java/com/courier/modules/shipment/application/bulk/BulkBookingExcelTest.java`

**Interfaces:**
- Produces:
  - `enum BulkMode { TBB, CASH }`
  - `enum BulkColumn` — constants in this order, each with `String key()`, `String header()`, `boolean required(BulkMode)`, `boolean inMode(BulkMode)`:
    `SENDER_NAME("senderName","Sender Name")`, `SENDER_PHONE("senderPhone","Sender Phone")`, `SENDER_ADDRESS("senderAddress","Sender Address")`, `SENDER_PINCODE("senderPincode","Sender Pincode")` — CASH only, required;
    `SHIPMENT_NO("shipmentNo","Shipment No")`, `RECEIVER_NAME("receiverName","Receiver Name")`*, `RECEIVER_PHONE("receiverPhone","Receiver Phone")`*, `RECEIVER_ADDRESS("receiverAddress","Receiver Address")`*, `RECEIVER_PINCODE("receiverPincode","Receiver Pincode")`*, `RECEIVER_AREA("receiverArea","Receiver Area")`, `SERVICE_TYPE("serviceType","Service Type")`*, `TYPE("type","Type")`, `PIECES("pieces","Pieces")`*, `WEIGHT_KG("weightKg","Weight (kg)")`*, `INVOICE_NO("invoiceNo","Invoice No")`, `INVOICE_DATE("invoiceDate","Invoice Date")`, `INVOICE_VALUE("invoiceValue","Invoice Value")`*, `SENDER_GSTIN("senderGstin","Sender GSTIN")`, `RECEIVER_GSTIN("receiverGstin","Receiver GSTIN")`, `HSN_CODE("hsnCode","HSN Code")`, `EWAY_BILL_NO("ewayBillNo","E-Way Bill No")`, `REMARKS("remarks","Remarks")` — both modes; `*` = required.
    `static List<BulkColumn> forMode(BulkMode)`.
  - `record BulkRow(int rowNo, Map<String, String> cells)` — `rowNo` is the Excel row number (header = 1, first data row = 2); `cells` keyed by `BulkColumn.key()`, values trimmed, blank → absent. `String get(BulkColumn c)` returns the value or `""`.
  - `record BulkParseResult(List<BulkRow> rows, List<String> fileErrors)`
  - `class BulkBookingExcel` (Spring `@Component`): `BulkParseResult parse(InputStream in, BulkMode mode)` and `byte[] template(BulkMode mode)`.
  - Constants: `MAX_ROWS = 500`.

- [ ] **Step 1: Write the failing tests** — build workbooks in-test with `XSSFWorkbook`:
  - `parsesCashFileByHeaderNameInAnyOrder` — headers shuffled and in lower case with extra spaces (`" receiver name "`); row cells land under the right keys; `rowNo` of the first data row is 2.
  - `missingRequiredColumnIsFileError` — CASH file without `Sender Pincode`: `fileErrors` contains `"Column \"Sender Pincode\" is missing."`, `rows` empty.
  - `tbbIgnoresSenderColumns` — TBB file that also has `Sender Name`: no `senderName` key in cells, no file error.
  - `numericAndDateCellsReadAsShown` — numeric `411001` → `"411001"`; numeric `9876543210` → `"9876543210"` (not `9.87E+09`); a date cell 2026-12-01 under Invoice Date → `"2026-12-01"`.
  - `blankRowsSkipped` — empty rows and a row of only spaces between data rows are not returned; `rowNo` of later rows still matches the Excel row.
  - `moreThan500RowsRefused` — 501 data rows: `fileErrors` = `["The file has 501 rows; the limit is 500. Split it into smaller files."]`, `rows` empty.
  - `notAnExcelFileRefused` — bytes `"hello"`: `fileErrors` = `["This is not an .xlsx file."]`.
  - `templateHasModeHeadersAndExampleRow` — `template(CASH)` re-parsed with `parse(…, CASH)` gives no file errors and exactly 1 row; `template(TBB)` header row has no `Sender Name`.

- [ ] **Step 2: Run** `cd backend && mvn -q -o test -Dtest=BulkBookingExcelTest` — Expected: compile FAIL (classes missing).

- [ ] **Step 3: Implement.** `DataFormatter(Locale.ROOT)` like `CustomerExcelImportService`; numeric cells that are whole numbers formatted with `BigDecimal.toPlainString()`; date-formatted cells as ISO `yyyy-MM-dd`. First sheet only, header = first non-blank row. Template: header row bold, one example row, column widths auto-sized.

- [ ] **Step 4: Run** same command — Expected: PASS (8 tests).

- [ ] **Step 5: Commit** — `feat(bulk-booking): read and template the bulk booking Excel`

---

### Task 2: Row to booking command

**Files:**
- Create: `backend/src/main/java/com/courier/modules/shipment/application/bulk/BulkCellError.java`
- Create: `backend/src/main/java/com/courier/modules/shipment/application/bulk/BulkRowMapper.java`
- Test: `backend/src/test/java/com/courier/modules/shipment/application/bulk/BulkRowMapperTest.java`

**Interfaces:**
- Consumes: `BulkRow`, `BulkColumn`, `BulkMode` (Task 1).
- Produces:
  - `record BulkCellError(String column, String message)` — `column` is a `BulkColumn.key()` or null for a row-level error.
  - `record BulkContext(BulkMode mode, UUID branchId, Customer customer)` — `customer` null in CASH.
  - `record Mapped(CreateShipmentCommand command, List<BulkCellError> errors)` — `command` null when `errors` non-empty.
  - `@Component class BulkRowMapper`: `BulkContext context(BulkMode mode, UUID branchId, UUID customerId)` (throws `BusinessRuleException("Pick the TBB customer to book for.")` when TBB and null id; `NotFoundException` when not in company or not a business customer) and `Mapped map(BulkRow row, BulkContext ctx, boolean withEwayBill)`.
  - Dependencies: `ServiceTypeRepository`, `PaymentModeRepository`, `PincodeRepository`, `PincodeAreaRepository`, `AreaRepository`, `CustomerRepository`.

Mapping (same request Quick Booking builds, `quick-booking.ts` `book()`):
- `bookingBranchId` = ctx branch; `manualShipmentNumber` = Shipment No or null; `deliveryType` DOOR; `shipmentType` DOCUMENT when Type = `DOCUMENT` (case-insensitive), NON_DOCUMENT when blank or `PARCEL`, else error on `type`: `"Type must be PARCEL or DOCUMENT."`
- CASH: sender name/address/contact/pickup pincode from the row; payment mode code `PAID`; `businessCustomerId` null.
- TBB: sender name = company name (else first + last), address = billing line1, line2, city joined with `", "` (blank → name), contact = `mobile`, pickup pincode = `billingPincode`; payment mode codes by `defaultPaymentMode`: CREDIT→[`TBB`], TOPAY→[`TOPAY`,`TO_PAY`], PAID→[`PAID`], null→[`TBB`], first that `findByCodeWithinCompany` finds; `businessCustomerId` = customer id.
- No payment mode found → row error `"No payment mode with code PAID is set up."` (codes joined with `/`).
- Service Type: match `findByCodeWithinCompany`, else active service type whose name equals ignoring case; none → error on `serviceType`: `"Unknown service type \"X\"."`
- Receiver Area: blank → null; else area linked to the receiver pincode (`PincodeAreaRepository.findByCompanyIdAndPincodeIdOrderByPrimaryDescCreatedAtAsc`) whose `Area` name equals ignoring case; none → error on `receiverArea`: `"\"X\" is not an area of pincode 411001."`
- Required cell blank → error on that column: `"<Header> is required."` Phones 10 digits else `"<Header> must be 10 digits."`; pincodes 6 digits else `"<Header> must be 6 digits."`; Pieces whole ≥ 1 else `"Pieces must be a whole number of at least 1."`; Weight > 0 else `"Weight (kg) must be more than 0."`; Invoice Value > 0 else `"Invoice Value must be more than 0."`; Invoice Date ISO `yyyy-MM-dd` or `dd-MM-yyyy` or `dd/MM/yyyy` else `"Invoice Date must be a date like 2026-12-19."`
- One item: name `Document`/`Parcel`, quantity = pieces, weight, declared value = Invoice Value, `hsnCode` (and `quantityUnit` `NOS` when HSN given); `numberOfPackages` = pieces; `declaredValue` = `invoiceValue` = Invoice Value; `invoiceNumber` = Invoice No text.
- `gst` block = Quick Booking's `quickGstBlock`: invoices from Invoice No split on `,` (each with Invoice Date; value = Invoice Value only when there is exactly one invoice), consignor GSTIN = Sender GSTIN (TBB blank → customer `gstNumber`), consignee GSTIN = Receiver GSTIN; null when all empty.
- `ewayBill` block only when `withEwayBill`: Quick Booking's `quickEwayBillBlock` (first invoice, date, `INVOICE`, both GSTINs, E-Way Bill No or null).
- `withEwayBill` true and neither a 12-digit E-Way Bill No nor (Invoice No + Invoice Date + HSN of 4/6/8 digits) → error on `ewayBillNo`: `"E-Way Bill needed: enter the 12-digit E-Way Bill No, or Invoice No, Invoice Date and HSN Code."`; E-Way Bill No present but not 12 digits → `"An E-Way Bill number is 12 digits."`

- [ ] **Step 1: Write the failing tests** (Mockito, `CompanyContext` set as in `CustomerExcelImportServiceTest`):
  - `cashRowBuildsQuickBookingShapedCommand` — asserts sender fields, PAID mode id, one item (quantity 3, weight 2.5, declared 1500), `invoiceValue` 1500, `deliveryType` DOOR, `businessCustomerId` null.
  - `tbbRowTakesSenderAndPaymentModeFromCustomer` — customer CREDIT → TBB mode id; sender = company name, billing pincode; `businessCustomerId` set; blank Sender GSTIN → customer GSTIN in `gst().consignor()`.
  - `serviceTypeMatchesCodeOrName` — `"sfc"` (code) and `"Surface Cargo"` (name, lower-cased in cell) both resolve.
  - `unknownServiceTypeIsCellError` — errors = `[("serviceType", "Unknown service type \"Rocket\".")]`, command null.
  - `unknownAreaIsCellError` — area not linked to the pincode → error on `receiverArea`.
  - `requiredAndFormatErrorsAllReportedAtOnce` — blank receiver name, 9-digit phone, pieces `0`: three errors, one per column.
  - `ewayBillRuleAboveThreshold` — `withEwayBill` true and nothing given → `ewayBillNo` error; with 12-digit number → no error and `ewayBill().ewayBillNumber()` set; with invoice no + date + HSN `8471` → no error.
  - `tbbWithoutCustomerRefused` — `context(TBB, branch, null)` throws `"Pick the TBB customer to book for."`
  - `missingPaymentModeIsRowError` — `findByCodeWithinCompany("PAID", …)` empty → row error (column null) `"No payment mode with code PAID is set up."`

- [ ] **Step 2: Run** `mvn -q -o test -Dtest=BulkRowMapperTest` — Expected: compile FAIL.
- [ ] **Step 3: Implement** `BulkRowMapper` per the mapping above. Build `CreateShipmentCommand` with its full canonical constructor (unused fields null).
- [ ] **Step 4: Run** — Expected: PASS (9 tests).
- [ ] **Step 5: Commit** — `feat(bulk-booking): turn an Excel row into a booking command`

---

### Task 3: Validate and book service

**Files:**
- Create: `backend/src/main/java/com/courier/modules/shipment/application/bulk/BulkBookingService.java`
- Test: `backend/src/test/java/com/courier/modules/shipment/application/bulk/BulkBookingServiceTest.java`

**Interfaces:**
- Consumes: `BulkRowMapper`, `BulkContext`, `BulkRow` (Tasks 1–2); `ShipmentService.preview(CreateShipmentCommand) → ShipmentPreview` and `ShipmentService.create(CreateShipmentCommand) → Shipment`.
- Produces:
  - `record BulkRowCheck(int rowNo, List<BulkCellError> errors, BigDecimal freight, BigDecimal netAmount, boolean ewayBillRequired)` — freight/net from `preview.charges().charge().getFreight()/getNetAmount()`, null when errors.
  - `record BulkRowResult(int rowNo, UUID shipmentId, String shipmentNumber, String error)`
  - `@Service class BulkBookingService` (NOT `@Transactional`):
    - `List<BulkRowCheck> validate(BulkMode mode, UUID branchId, UUID customerId, List<BulkRow> rows)`
    - `List<BulkRowResult> book(BulkMode mode, UUID branchId, UUID customerId, List<BulkRow> rows)`
    - both `@PreAuthorize("@ticks.can('quick-booking', 'CREATE')")`.

Behaviour:
- `validate`, per row: `map(row, ctx, false)`; errors → return them. Else `preview(command)`; on `BusinessRuleException`/`NotFoundException` → one error, column from `columnFor(message)`. If `preview.ewayBillRequired()` → `map(row, ctx, true)` and add its errors. Also duplicate Shipment No across `rows` (case-insensitive) → error on `shipmentNo` for every row sharing it: `"Shipment No 123 is used on rows 4 and 9."`
- `columnFor(String message)` — lower-cased message contains: `"delivery pincode"`/`"destination"` → `receiverPincode`; `"pickup pincode"` → `senderPincode` (CASH) / null (TBB); `"weight"` → `weightKg`; `"gstin"` + `"consignor"` or `"sender"` → `senderGstin`; `"gstin"` + `"consignee"` or `"receiver"` → `receiverGstin`; `"e-way"` → `ewayBillNo`; `"shipment number"` → `shipmentNo`; `"service"` → `serviceType`; else null.
- `book`: rows > 50 → `BusinessRuleException("Book at most 50 rows at a time.")`. Rows in order; for each: run the validate logic for that row; errors → result with `error` = first message; else `create(map(row, ctx, required).command())`; success → id + shipment number; any `RuntimeException` from `create` → `error` = its message (or `"Booking failed."` when blank) and continue.

- [ ] **Step 1: Write the failing tests:**
  - `validateReturnsFreightForGoodRow` — preview stubbed with freight 120, net 141.60 → check has no errors, freight 120.
  - `previewRefusalMapsToColumn` — preview throws `BusinessRuleException("Delivery pincode 999999 is not serviceable.")` → error column `receiverPincode`.
  - `ewayRequiredAddsEwayCheck` — preview `ewayBillRequired` true, row with no bill data → `ewayBillNo` error.
  - `duplicateShipmentNoFlagsBothRows` — rows 2 and 5 both `SN1` → both rows carry `"Shipment No SN1 is used on rows 2 and 5."`
  - `bookContinuesAfterAFailedRow` — 3 rows; `create` throws `BusinessRuleException("Insufficient wallet balance.")` on row 2 → results: row 1 booked, row 2 error `"Insufficient wallet balance."`, row 3 booked; `create` called 3 times.
  - `bookSkipsRowsThatFailValidation` — invalid row → `create` never called for it.
  - `bookRefusesMoreThan50Rows` — 51 rows → throws, `create` never called.
  - `serviceIsNotTransactional` — `BulkBookingService.class.isAnnotationPresent(Transactional.class)` false and neither method annotated (guards per-row commits).

- [ ] **Step 2: Run** `mvn -q -o test -Dtest=BulkBookingServiceTest` — Expected: compile FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** — Expected: PASS (8 tests).
- [ ] **Step 5: Commit** — `feat(bulk-booking): validate and book rows one by one`

---

### Task 4: REST endpoints

**Files:**
- Create: `backend/src/main/java/com/courier/modules/shipment/api/BulkBookingController.java`
- Create: `backend/src/main/java/com/courier/modules/shipment/api/dto/BulkBookingDtos.java`
- Test: `backend/src/test/java/com/courier/modules/shipment/api/BulkBookingControllerTest.java`

**Interfaces:**
- Consumes: `BulkBookingExcel` (Task 1), `BulkBookingService` (Task 3).
- Produces (all under `/api/v1/shipments/bulk`, envelope `ApiResponse` except the template):
  - `GET /template?mode=TBB|CASH` → `.xlsx` bytes, `Content-Disposition: attachment; filename="bulk-booking-tbb.xlsx"` / `"bulk-booking-cash.xlsx"`.
  - `POST /parse` multipart `file`, `mode` → `BulkParseResponse(List<BulkRowDto> rows, List<String> fileErrors)`; file > 5 MB → `BusinessRuleException("The file is larger than 5 MB.")`.
  - `POST /validate` body `BulkBookingRequest` → `List<BulkRowCheck>`.
  - `POST /book` body `BulkBookingRequest` → `List<BulkRowResult>`.
  - DTOs in `BulkBookingDtos`: `record BulkRowDto(int rowNo, Map<String,String> cells)`; `record BulkBookingRequest(@NotNull BulkMode mode, @NotNull UUID branchId, UUID customerId, @NotNull @Size(max = 500) List<BulkRowDto> rows)`; `record BulkParseResponse(...)`.
  - Template and parse methods also carry `@PreAuthorize("@ticks.can('quick-booking', 'CREATE')")`.

- [ ] **Step 1: Write the failing tests** (plain unit test with mocks, as `ShipmentMovementControllerTest`):
  - `templateNamesFileByMode` — header filename `bulk-booking-cash.xlsx` for CASH.
  - `parseRefusesLargeFile` — `MockMultipartFile` of 5 MB + 1 byte → throws `"The file is larger than 5 MB."`, parser not called.
  - `validateAndBookPassRowsThrough` — service called with the same mode, branch, customer and row numbers/cells.
- [ ] **Step 2: Run** `mvn -q -o test -Dtest=BulkBookingControllerTest` — Expected: compile FAIL.
- [ ] **Step 3: Implement** controller; Swagger `@Operation` summaries like `ShipmentController`.
- [ ] **Step 4: Run** — Expected: PASS. Then full backend suite `cd backend && mvn -q -o test` — Expected: 0 failures.
- [ ] **Step 5: Commit** — `feat(bulk-booking): bulk booking endpoints`

---

### Task 5: Frontend model, service and row logic

**Files:**
- Create: `frontend/src/app/features/shipment/bulk/bulk-booking.model.ts`
- Create: `frontend/src/app/features/shipment/bulk/bulk-booking.service.ts`
- Create: `frontend/src/app/features/shipment/bulk/bulk-booking.util.ts`
- Test: `frontend/src/app/features/shipment/bulk/bulk-booking.util.spec.ts`, `frontend/src/app/features/shipment/bulk/bulk-booking.service.spec.ts`

**Interfaces:**
- Consumes: endpoints from Task 4; `ApiService.post`, `ApiService.getBlob`; `API.shipments` (`'/shipments'`).
- Produces:
  - model: `type BulkMode = 'TBB' | 'CASH'`; `interface BulkColumnDef { key: string; header: string; required: boolean }`; `const BULK_COLUMNS: Record<BulkMode, BulkColumnDef[]>` (same keys, headers, order and required flags as Task 1); `interface BulkRowDto { rowNo: number; cells: Record<string, string> }`; `interface BulkCellError { column: string | null; message: string }`; `interface BulkRowCheck { rowNo; errors: BulkCellError[]; freight: number | null; netAmount: number | null; ewayBillRequired: boolean }`; `interface BulkRowResult { rowNo; shipmentId: string | null; shipmentNumber: string | null; error: string | null }`; `type BulkStatus = 'CHECKING' | 'READY' | 'ERROR' | 'BOOKING' | 'BOOKED' | 'FAILED'`; `interface BulkGridRow { rowNo; cells; status: BulkStatus; errors: BulkCellError[]; freight: number | null; shipmentId: string | null; shipmentNumber: string | null; failure: string | null }`.
  - service `BulkBookingService` (`providedIn: 'root'`): `template(mode)` → `Observable<Blob>`; `parse(file, mode)`; `validate(req)`; `book(req)`.
  - util (pure functions):
    - `toGridRows(rows: BulkRowDto[]): BulkGridRow[]` — status `CHECKING`.
    - `applyChecks(grid, checks): BulkGridRow[]` — matching rowNo: errors, freight, status READY/ERROR; never touches BOOKED rows.
    - `bookableRows(grid): BulkGridRow[]` — status READY only.
    - `chunk<T>(list: T[], size: number): T[][]`
    - `applyResults(grid, results): BulkGridRow[]` — success → BOOKED with number; error → FAILED with `failure`.
    - `editCell(grid, rowNo, key, value): BulkGridRow[]` — sets cell, status CHECKING, clears errors/failure; refuses (returns grid unchanged) for BOOKED rows.
    - `summary(grid): { total: number; ready: number; errors: number; booked: number; failed: number; readyFreight: number }`
    - `cellError(row, key): string | null`

- [ ] **Step 1: Write failing specs:**
  - util: `applyChecks` sets READY/ERROR and leaves a BOOKED row unchanged; `bookableRows` excludes ERROR, CHECKING, BOOKING, BOOKED, FAILED; `chunk([1..120], 50)` lengths `[50, 50, 20]`; `applyResults` marks BOOKED/FAILED; `editCell` on BOOKED row returns same grid; `editCell` on READY row → CHECKING with new value; `summary` counts and sums ready freight.
  - service: `parse` posts `FormData` with `file` and `mode` to `/shipments/bulk/parse`; `book` posts to `/shipments/bulk/book`; `template('TBB')` calls `getBlob('/shipments/bulk/template', { mode: 'TBB' })`.
- [ ] **Step 2: Run** `cd frontend && npx ng test --watch=false --include src/app/features/shipment/bulk` — Expected: FAIL (files missing).
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** — Expected: PASS.
- [ ] **Step 5: Commit** — `feat(bulk-booking-ui): bulk booking model, service and row logic`

---

### Task 6: Bulk Booking page, route and sidebar

**Files:**
- Create: `frontend/src/app/features/shipment/bulk/bulk-booking.ts`
- Test: `frontend/src/app/features/shipment/bulk/bulk-booking.spec.ts`
- Modify: `frontend/src/app/app.routes.ts` (next to the `shipments/quick` route)
- Modify: `frontend/src/app/core/navigation/navigation.config.ts` (after `quick-booking`), the `NavNode` type, and `frontend/src/app/core/navigation/navigation.service.ts` `canSee`
- Modify: `frontend/src/app/features/shipment/quick-booking.ts` (header link "Bulk upload" → `/shipments/bulk`)
- Test: existing `navigation.service` spec file (add one case)

**Interfaces:**
- Consumes: Task 5 service and util; `CustomerService.businessCustomers()`; branch default the way `QuickBooking` sets `myBranchId`; `ShipmentPrintDataService.buildMany(ids)` + `printShipmentCopies(list)`; `NotificationService`.
- Produces: standalone component `BulkBooking`; route `{ path: 'shipments/bulk', title: 'Bulk Booking', canActivate: [tickGuard], data: { roles: SHIPMENT_WRITERS, tick: { menu: 'quick-booking', action: 'CREATE' } } }`; nav node `{ id: 'bulk-booking', title: 'Bulk Booking', icon: 'upload_file', route: '/shipments/bulk', permission: 'SHIPMENT_CREATE', roles: OPS_BOOKING, tick: { menu: 'quick-booking', action: 'CREATE' } }`; `NavNode.tick?: { menu: string; action: string }` — `canSee` returns `ticks.can(node.tick.menu, node.tick.action)` when set, before the existing rules.

Page behaviour (spec "Screen" section):
- Mode toggle TBB / Normal (cash); TBB shows a business-customer `app-autocomplete`; upload disabled in TBB until a customer is picked. Changing mode or customer with rows present asks to confirm, then clears the table.
- Download template, Upload `.xlsx` (`accept=".xlsx"`). File errors shown in a banner; rows → `toGridRows` → validate all rows in chunks of 50 → `applyChecks`.
- Table: columns from `BULK_COLUMNS[mode]` plus Row, Freight, Status, delete button. Cells are `<input>`s; cell with `cellError` gets class `bad` and `title` = message. Row-level errors (column null) in the Status cell. BOOKED rows read-only, green, show shipment number.
- Edit: `editCell`, then validate that row only after 400 ms of no typing for that row.
- Filter chips All / Errors / Ready / Booked; summary bar from `summary()`.
- "Book N ready rows": disabled when N = 0, while any row is CHECKING, or while booking. On click: mark rows BOOKING, send `bookableRows` in chunks of 50 one after another, `applyResults` after each. Afterwards notify `"Booked X of Y rows."`
- "Print booked" visible when any BOOKED: prints all booked ids.
- `@HostListener('window:beforeunload')` prevents leaving while any row is not BOOKED.

- [ ] **Step 1: Write failing specs:**
  - `bulk-booking.spec.ts`: (a) TBB mode with no customer → upload input disabled; (b) after parse+validate stub with one READY and one ERROR row, Book button text `Book 1 ready row` and the ERROR row's bad cell has class `bad`; (c) clicking Book twice quickly calls `service.book` once; (d) after a book result with a shipment number the row shows it and its inputs are read-only.
  - navigation spec: node with `tick: { menu: 'quick-booking', action: 'CREATE' }` is visible exactly when `ticks.can('quick-booking','CREATE')` is true.
- [ ] **Step 2: Run** `npx ng test --watch=false --include src/app/features/shipment/bulk --include src/app/core/navigation` — Expected: FAIL.
- [ ] **Step 3: Implement** page, route, nav node, `canSee` branch, Quick Booking link. Reuse existing table styles (`item-entry-grid.ts` is the editable-cell precedent).
- [ ] **Step 4: Run** the spec command — Expected: PASS. Then `npx ng test --watch=false` (all) — Expected: 0 failures; `npx ng build --configuration development` — Expected: exit 0.
- [ ] **Step 5: Commit** — `feat(bulk-booking-ui): Bulk Booking page with editable table`

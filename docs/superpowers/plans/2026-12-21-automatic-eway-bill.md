# Automatic E-Way Bill Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Raise Part-A at booking and send Part-B at dispatch without staff action, retry what can be retried, and show staff the rest, with everything ready except the chosen GSP's connection.

**Architecture:** The existing flow stays (scheduler after commit, `EwayBillGspWorker` claims, calls, logs, finishes). A new `NicEwayBillClient` implements `EwayBillProvider` in NIC's format over a small `NicTransport` interface, so a real GSP later supplies only a transport (login, addresses, envelope). Two scheduled jobs recover and expire bills, and a monitor page lists what needs a person.

**Tech Stack:** Java 21, Spring Boot, JPA, Flyway, MySQL 8.0, JUnit 5, Mockito, AssertJ; Angular 20, Vitest.

**Spec:** `docs/superpowers/specs/2026-12-21-automatic-eway-bill-design.md`

## Global Constraints

- With no enabled GSP account, booking, edit, dispatch and retry behave exactly as today. Only the monitor page is new.
- Booking may be refused only by the checks in Tasks 6 and 7. Dispatch is never refused or rolled back because of a bill: warn and allow.
- Automatic Part-A: one invoice, `REGULAR` transaction, road, sender authorised or unregistered.
- Bill numbers are strings of 12 or 14 digits. Never parse one into a number type in our own code.
- Never raise a second Part-A when an earlier attempt's result is unknown.
- NIC values come from https://docs.ewaybillgst.gov.in/apidocs/ v1.03. The GSP's own envelope is not guessed.
- No new Maven or npm dependency. Migrations are forward-only: `V193`, `V194` (take the next free numbers if used).
- Secrets are never logged, returned or placed in a message.
- The fake GSP lives in `src/test` only.
- Commit messages end with `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`. No push without the owner's yes.

Paths: `EWB` = `backend/src/main/java/com/courier/modules/ewaybill`, `EWBT` = the same under `backend/src/test/java`, `FE` = `frontend/src/app`.
Backend test: `cd backend && mvn -q -o test -Dtest=<Class>`. Frontend test: `cd frontend && npx ng test --watch=false --include <path>`.

## Review Focus

1. **Dispatch while Part-A is still running:** the vehicle is kept and Part-B follows. (Task 3)
2. **GSP answers after our timeout:** the bill already exists; Ambox finds it and never raises another. (Task 8)
3. **Wrong GSP password:** calls stop after the first login refusal, and waiting bills resume once the account is saved. (Task 8)
4. **Shipment edited while its bill waits for retry:** the retry sends the corrected data, not the old copy. (Task 11)
5. **Hub dispatches the same shipment again in the same vehicle:** no second Part-B is sent. (Task 3)

---

### Task 1: Database and entity fields

**Files:**
- Create: `backend/src/main/resources/db/migration/V193__automatic_eway_bill.sql`, `EWB/domain/EwayBillConsignor.java`, `EWB/domain/EwayBillConsignorRepository.java`
- Modify: `EWB/domain/EwayBill.java`, `EWB/domain/CompanyEwayBillConfig.java`, `EWB/domain/EwayBillAttemptOutcome.java`, `EWB/domain/EwayBillOperation.java`
- Test: `EWBT/domain/EwayBillTest.java`

**Interfaces — Produces:**
- `eway_bill` columns and fields: `part_b_wanted BOOLEAN NOT NULL DEFAULT FALSE`, `dispatch_from_place VARCHAR(100)`, `dispatch_from_state_code VARCHAR(2)`, `next_retry_at TIMESTAMP(6)`, `first_failed_at TIMESTAMP(6)`, `auto_retries INT NOT NULL DEFAULT 0`, `test_bill BOOLEAN NOT NULL DEFAULT FALSE`; index `(status, next_retry_at)`.
- `company_ewaybill_config`: `blocked_at TIMESTAMP(6)`, `blocked_reason VARCHAR(500)`; `boolean isBlocked()`.
- `eway_bill_consignors`: `gstin VARCHAR(15)`, `name VARCHAR(150)`, `authorised BOOLEAN`, `authorised_on DATE`, `authorised_note VARCHAR(500)`, `e_invoice_enabled BOOLEAN`, the standard audit columns as in `V189`, unique `(company_id, gstin)`.
- `EwayBillConsignorRepository`: `findAllWithinCompany(UUID)`, `findByIdWithinCompany(UUID id, UUID companyId)`, `Optional<EwayBillConsignor> findByGstinWithinCompany(String gstin, UUID companyId)`.
- `EwayBill.raisedByAmbox()`: has a number and a `partAGeneratedAt`.
- `EwayBillAttemptOutcome` gains `UNAVAILABLE` and `ACCOUNT`; `EwayBillOperation` gains `EXTEND` and `STATUS`.

- [ ] **Step 1: Write the failing test** — `raisedByAmboxOnlyWhenProviderIssued`: a bill with number `123456789012` and `partAGeneratedAt` set returns true; after `acceptTypedNumber()` it returns false; with no number it returns false. `typedNumberClearsRetry`: `acceptTypedNumber()` sets `nextRetryAt`, `firstFailedAt` null, `autoRetries` 0, `testBill` false.
- [ ] **Step 2: Run** `-Dtest=EwayBillTest` — Expected: compile FAIL.
- [ ] **Step 3: Implement** the migration, entity, repository and fields above.
- [ ] **Step 4: Run** the test — Expected: PASS. Start the app on local MySQL — Expected: `V193` applied, health `UP` (`ddl-auto: validate` proves the mapping).
- [ ] **Step 5: Commit** `feat(ewaybill): columns for retry, vehicle hand-over and customer authorisation`

### Task 2: Provider contract

**Files:**
- Modify: `EWB/application/provider/EwayBillProvider.java`, `EWB/application/gsp/EwayBillGspWorker.java`, `EWB/infrastructure/EwayBillGspProvider.java`
- Test: `EWBT/application/EwayBillServiceImplTest.java`

**Interfaces — Produces** (in `EwayBillProvider`; existing constructors and factories stay as overloads):
- `enum FailureKind { REJECTED, UNKNOWN, UNAVAILABLE, ACCOUNT }`
- `PartAResult`, `PartBResult`, `CancelResult`: replace `outcomeUnknown` with `FailureKind failureKind` (null on success) and `String errorCode`; method `outcomeUnknown()` stays. Factories `unavailable(...)`, `accountRefused(...)`, `rejected(..., String errorCode)`.
- `PartBResult` gains `Instant validFrom, Instant validUntil`.
- `PartBRequest` gains `String fromPlace, String fromStateCode`. `leg` 1 means first time; above 1 means transshipment.
- `default VehicleLookupResult findVehicle(String ewayBillNumber, String vehicleNumber)`; record `(boolean supported, boolean found, Instant validUntil, String failureReason)`; default unsupported.
- `default ExtendResult extend(ExtendRequest request)`; `ExtendRequest(String ewayBillNumber, String vehicleNumber, String fromPlace, String fromStateCode, String fromPincode, int remainingKm, String reasonCode, String remarks, String requestId)`; `ExtendResult(boolean success, Instant validUntil, FailureKind failureKind, String failureReason)`.
- `default ConnectionResult testConnection()`; record `(boolean supported, boolean ok, String message)`.

- [ ] **Step 1: Write the failing tests** — `partBValiditySaved`: Part-B success with `validUntil` 2027-01-05T18:29:00Z stores it; `partBWithoutValidityKeepsOldOne`: a success with null leaves the stored value. `unavailableIsNotRejected`: `unavailable` gives status `FAILED` and `lastAttemptOutcome` `UNAVAILABLE`; `accountRefused` gives `ACCOUNT`.
- [ ] **Step 2: Run** `-Dtest=EwayBillServiceImplTest` — Expected: compile FAIL.
- [ ] **Step 3: Implement** the records and map each `FailureKind` to its outcome in the worker. In the generic provider a connect failure or HTTP 5xx is `UNAVAILABLE`, 401/403 is `ACCOUNT`, and a timeout after sending stays `UNKNOWN`.
- [ ] **Step 4: Run** `-Dtest='EwayBill*'` — Expected: PASS.
- [ ] **Step 5: Commit** `feat(ewaybill): tell refused, unreachable and unanswered calls apart`

### Task 3: Dispatch never loses the vehicle

**Files:**
- Create: `EWB/application/gsp/EwayBillDispatchRecorder.java`, `EWB/domain/VehicleNumber.java`
- Modify: `EWB/application/EwayBillService.java`, `EwayBillServiceImpl.java`, `gsp/EwayBillCallScheduler.java`, `gsp/EwayBillGspWorker.java`; `modules/manifest/domain/BranchDirectoryPort.java`; `modules/company/infrastructure/ManifestBranchDirectory.java`; `modules/manifest/application/ManifestServiceImpl.java:521`
- Test: `EWBT/application/gsp/EwayBillDispatchRecorderTest.java`, `EWBT/domain/VehicleNumberTest.java`, `EwayBillServiceImplTest`, `ManifestServiceImplTest`

**Interfaces — Produces:**
- `record DispatchDetails(String vehicleNumber, String transportMode, String fromPlace, String fromPincode)` in `EwayBillService`.
- `void triggerPartBForShipments(Collection<UUID> shipmentIds, DispatchDetails details)` replaces the four-argument method.
- `EwayBillCallScheduler.dispatched(UUID companyId, Collection<UUID> shipmentIds, DispatchDetails details)`: after commit, records and then calls Part-B for each returned id. The dispatch transaction itself writes no bill row, so a bill can never roll dispatch back.
- `List<UUID> EwayBillDispatchRecorder.record(UUID companyId, Collection<UUID> shipmentIds, DispatchDetails details)`: one new transaction per bill, up to 3 attempts on `OptimisticLockingFailureException`; returns bills ready for Part-B now.
- `BranchRef` gains `String city, String postalCode` (old constructors kept).
- `VehicleNumber.normalize(String)`: upper case, spaces and dashes removed. `VehicleNumber.isValid(String)`: length 7–15 and
  `^([A-Z]{2}\d{2,3}[A-Z]{0,3}\d{4}|[A-Z]{3}\d{4}|(DF|TM|BP|NP)[A-Z0-9]{5,13})$`.

Rules for the newest live bill of each shipment:

| Bill | Action |
|---|---|
| `PART_A_PENDING`, or `FAILED` without a number | store vehicle, place, state; `part_b_wanted = true` |
| `PART_A_GENERATED`, `PART_B_PENDING`, or `FAILED` with a number | store; `PART_B_PENDING`; send now |
| `GENERATED`, different vehicle, GSP present | store; `PART_B_PENDING`; send now |
| `GENERATED`, same vehicle | nothing |
| `EXPIRED`, `CANCELLED`, or validity passed | nothing |
| Company with no GSP | today's rule only: `PART_A_GENERATED` is sent, all else untouched |

- [ ] **Step 1: Write the failing tests**
  - `VehicleNumberTest`: `"mh 12-ab 1234"` normalizes to `MH12AB1234`; valid: `MH12AB1234`, `MH121234`, `MH12A1234`, `MH12ABC1234`, `ABC1234`, `TM123456`; invalid: `MH12`, `12AB1234`, `null`.
  - `vehicleKeptWhilePartARuns`: pending bill, dispatch, then Part-A success; provider receives one `updatePartB` with the vehicle and the bill is `GENERATED`.
  - `failedFirstLegIsPickedUpByNextDispatch`: `FAILED` with a number, new vehicle, ends `GENERATED`.
  - `sameVehicleSendsNothing`: `GENERATED`, same vehicle written `MH 12 AB 1234`; no provider call.
  - `noStateForBranchPincodeFails`: empty `GstStateLookupPort` gives `FAILED` with an error containing `check the branch's pincode`; no provider call.
  - `badVehicleFormatFails`: `FAILED`, error contains `vehicle number`; no provider call.
  - `recorderRetriesOnLockConflict`: `save` throws once, then succeeds; the vehicle is stored.
  - `ManifestServiceImplTest.dispatchPassesBranchPlace`: details carry the booking branch's city and pincode; `dispatchSurvivesEwayBillFailure`: the service throws and dispatch still returns.
- [ ] **Step 2: Run** the four classes — Expected: compile FAIL.
- [ ] **Step 3: Implement.** The worker's Part-A finish reports whether `part_b_wanted` was set, and Part-B is then run at once. A Part-B success clears the flag. The worker's `finish` also retries 3 times on a lock conflict, so an issued number is never lost. `null` place details (old callers) are not allowed.
- [ ] **Step 4: Run** the four classes — Expected: PASS. Adjust `notPastPartAIsSkipped` to assert the vehicle is stored and no call is made yet.
- [ ] **Step 5: Commit** `fix(ewaybill): keep the vehicle when dispatch comes before Part-A or after a failure`

### Task 4: NIC codes and format

**Files:**
- Create: `EWB/infrastructure/nic/NicCodes.java`, `NicEwayBillFormat.java`
- Test: `EWBT/infrastructure/nic/NicEwayBillFormatTest.java`

**Interfaces — Produces:**
- `NicEwayBillFormat`: `Map<String,Object> partA(PartARequest)`, `partB(PartBRequest)`, `cancel(CancelRequest)`, `extend(ExtendRequest)`; `static Instant parseTime(String)`.
- Codes: supply `O/I`; sub-supply Supply 1, Import 2, Export 3, Job Work 4, For Own Use 5, Job Work Returns 6, Sales Return 7, Others 8, SKD/CKD/Lots 9, Line Sales 10, Recipient Not Known 11, Exhibition 12; document `INV BIL BOE CHL OTH`; cancel Duplicate 1, Order Cancelled 2, Data Entry Mistake 3, Others 4; Part-B reason first time `4`, transshipment `2`; extension reasons 1, 2, 4, 5, 99.

- [ ] **Step 1: Write the failing tests**
  - `partAForTransporter`: `supplyType` `"O"`, `subSupplyType` `"1"`, `docType` `"INV"`, `docDate` `"21/12/2026"`, `transactionType` 1, `fromPincode` 411001 as a number, `transporterId` set; `vehicleNo`, `transMode`, `transDocNo` are `""`.
  - `unregisteredPartyIsUrp`: null consignee GSTIN gives `toGstin` `"URP"`.
  - `blankDistanceIsZero`: `transDistance` `"0"`; 350 gives `"350"`.
  - `longAddressSplits`: 200 characters fill `fromAddr1` (120) and `fromAddr2` (80); a 300-character address is cut at 240; a 130-character name is cut to 100; place to 50.
  - `totals`: `totalValue`, `cgstValue`, `sgstValue`, `igstValue`, `cessValue`, `totInvValue` have scale 2; `otherValue` and `cessNonAdvolValue` are 0.
  - `partBFields`: leg 1 gives `reasonCode` `"4"`, leg 2 gives `"2"`; `transMode` `"1"`, `vehicleType` `"R"`, `fromState` 27; `reasonRem` is not blank and at most 50.
  - `fourteenDigitNumber`: `ewbNo` serialises as `12345678901234`.
  - `extendOnRoad`: `transMode` `"1"`, `consignmentStatus` `"M"`, `transitType` `""`.
  - `parseTime`: `"25/09/2018 10:30:00 AM"` is `2018-09-25T05:00:00Z`; `"21/05/2018 23:59:00 PM"` is `2018-05-21T18:29:00Z`; `"26/09/2018 12.00:00 PM"` is `2018-09-26T06:30:00Z`; null, blank and unreadable text give null.
- [ ] **Step 2: Run** `-Dtest=NicEwayBillFormatTest` — Expected: compile FAIL.
- [ ] **Step 3: Implement.** `CREDIT_NOTE` has no NIC code and throws `IllegalArgumentException`; Task 6 stops it earlier. For times, treat `.` after the hour as `:`, and ignore `AM/PM` when the hour is above 12.
- [ ] **Step 4: Run** — Expected: PASS.
- [ ] **Step 5: Commit** `feat(ewaybill): build requests in the government's format`

### Task 5: NIC client and fake GSP

**Files:**
- Create: `EWB/infrastructure/nic/NicTransport.java`, `NicTransportException.java`, `NicEwayBillClient.java`
- Create (test): `EWBT/infrastructure/nic/FakeGsp.java`, `NicEwayBillClientTest.java`

**Interfaces**
- Consumes: Task 2 records, Task 4 format.
- Produces: `interface NicTransport { Map<String,Object> send(NicAction action, Map<String,Object> body, String requestId); void login(); }`, `enum NicAction { GENERATE, UPDATE_VEHICLE, CANCEL, EXTEND, GET_BY_DOCUMENT, GET_DETAILS }`. The transport returns the decrypted `data` or throws `NicTransportException(FailureKind kind, String errorCode, String message)`.
- `new NicEwayBillClient(String name, NicTransport transport, NicEwayBillFormat format)` implements every `EwayBillProvider` method.
- `FakeGsp`: JDK `HttpServer` on a free port plus a test transport; modes `OK, REFUSE(code), TIMEOUT_AFTER_SAVING, DOWN, BAD_LOGIN`; exposes `int generateCalls()`, `Map<String,String> billsByDocument()`.

- [ ] **Step 1: Write the failing tests** — `generatesAndReadsNumber` (12-digit number kept as text; missing `validUpto` gives null validity); `refusalCarriesCode` (code `720` gives `REJECTED` and `errorCode` `"720"`); `timeoutAfterSavingIsUnknown`; `downIsUnavailable`; `badLoginIsAccount`; `duplicateDocumentIsLookedUp` (code `604` with the lookup finding our bill gives success, lookup not finding it gives `REJECTED` with "already has an E-Way Bill"); `vehicleFoundInDetails` (reads NIC's misspelt `VehiclListDetails`; vehicle compared after normalizing); `discardedStatus` (`status` `DIS` returned as `remoteStatus`); `replyWithoutNumberIsUnknown`.
- [ ] **Step 2: Run** — Expected: compile FAIL.
- [ ] **Step 3: Implement.** A reply marked successful without a number is `UNKNOWN`, since the bill may exist. No factory is registered: that comes with the chosen GSP.
- [ ] **Step 4: Run** `-Dtest=NicEwayBillClientTest` — Expected: PASS.
- [ ] **Step 5: Commit** `feat(ewaybill): client for the government API, waiting for a GSP connection`

### Task 6: Checks before sending

**Files:**
- Create: `EWB/application/EwayBillPreflight.java`
- Modify: `EWB/application/provider/EwayBillProviderResolver.java`, `EwayBillGspWorker.java`
- Test: `EWBT/application/EwayBillPreflightTest.java`, `EwayBillServiceImplTest`

**Interfaces — Produces:**
- `Result EwayBillPreflight.check(EwayBill bill, List<EwayBillItem> lines, LocalDate today)`; `record Problem(String field, String message)`; `record Result(List<Problem> errors, List<Problem> warnings)`, `String summary()` joins error messages with a space.
- `boolean EwayBillProviderResolver.hasEnabledAccount(UUID companyId)`: true when any account is enabled, blocked or not.

- [ ] **Step 1: Write the failing tests** — one per rule, each asserting the `field`, starting from one valid bill that yields no errors:
  document number `ABC/2026-27/000123` (18) refused, 16 allowed, `INV_1` refused; date tomorrow refused, 180 days ago allowed, 181 refused; pincode `4110` refused; missing state code refused; no lines, 251 lines, only HSN `99…`, missing HSN and missing taxable value refused; both states 27 with IGST refused, 27 to 29 with CGST refused, all rates zero allowed; tax above invoice by ₹2.00 no warning, by ₹2.01 a warning and no error; `CREDIT_NOTE` and `BILL_TO_SHIP_TO` refused with "enter the E-Way Bill number". `allProblemsReturnedTogether`: three faults give three errors.
  In `EwayBillServiceImplTest`: `invalidBillIsNotSent`: account enabled, bad pincode; no provider call, `FAILED`, outcome `REJECTED`, `lastError` equals `summary()`.
- [ ] **Step 2: Run** — Expected: compile FAIL.
- [ ] **Step 3: Implement.** The worker checks after resolving the provider and only when `Resolved.account()` is not null. "Today" is India time.
- [ ] **Step 4: Run** both classes — Expected: PASS.
- [ ] **Step 5: Commit** `feat(ewaybill): check a bill before it is sent`

### Task 7: Authorised customers and the booking gate

**Files:**
- Create: `EWB/application/EwayBillConsignorService.java`, `EwayBillConsignorServiceImpl.java`, `EWB/application/EwayBillAutomationGate.java`, `EWB/api/EwayBillConsignorController.java`, `EWB/api/dto/EwayBillConsignorRequest.java`, `EwayBillConsignorResponse.java`
- Modify: `EwayBillService.java` (`ShipmentEwayBillContext` gains `int invoiceCount`, old constructors default to 1), `EwayBillServiceImpl.java`, `EwayBillGspWorker.java`, `ShipmentServiceImpl.java:3241`, `AuditAction.java` (`EWAY_BILL_CONSIGNOR_UPDATED`)
- Test: `EWBT/application/EwayBillAutomationGateTest.java`, `EwayBillConsignorServiceImplTest.java`, `EwayBillServiceImplTest`

**Interfaces — Produces:**
- `Optional<String> EwayBillAutomationGate.refusal(UUID companyId, EwayBill bill, List<EwayBillItem> lines, int invoiceCount)`: empty means go; otherwise the message for the desk. Always empty when `hasEnabledAccount` is false.
- `void EwayBillConsignorService.markEInvoice(UUID companyId, String gstin, String name)`: internal, creates the row if missing, leaves `authorised` unchanged.
- REST `/api/v1/eway-bill-consignors`: `GET`, `POST`, `PUT /{id}`; `COMPANY_ADMIN` only. `authorised = true` needs `authorisedOn`.

Messages, in this order:
1. More than one invoice: `This booking has more than one invoice. Make the E-Way Bills on the portal and enter the number.`
2. E-invoice sender with a tax invoice: `<name> uses e-invoicing, so the E-Way Bill must come from their e-invoice. Enter the E-Way Bill number.`
3. Registered sender not authorised or not listed: `<name> has not authorised us to make E-Way Bills. Enter the E-Way Bill number.`
4. Preflight errors: their `summary()`.

- [ ] **Step 1: Write the failing tests** — gate: one test per message; `unregisteredSenderGoes`; `authorisedSenderGoes`; `eInvoiceSenderWithDeliveryChallanGoes` (authorised); `noAccountNeverRefuses`. Service: `refusalStopsBooking` (`generatePartAForShipment` throws `BusinessRuleException` with the message, no call scheduled); `typedNumberSkipsGate`; `code720MarksEInvoice` (provider rejects with `720`; `markEInvoice` called; `lastError` is message 2). Consignor service: duplicate GSTIN refused, invalid GSTIN refused, `authorised` without a date refused.
- [ ] **Step 2: Run** — Expected: compile FAIL.
- [ ] **Step 3: Implement.** The gate runs inside `generatePartAForShipment` after the typed-number branch, in the booking's transaction, so a refusal undoes the booking. Bulk booking reports it on its row through the existing path. `invoiceCount` is the size of the shipment's invoice list.
- [ ] **Step 4: Run** the three classes and `-Dtest='Shipment*,Bulk*'` — Expected: PASS.
- [ ] **Step 5: Commit** `feat(ewaybill): automatic bills only for customers who authorised us`

### Task 8: Automatic retry and account block

**Files:**
- Create: `EWB/application/gsp/RetrySchedule.java`, `EWB/application/gsp/EwayBillRecoveryJob.java`
- Modify: `EwayBillGspWorker.java`, `EwayBillServiceImpl.java`, `EwayBillController.java`, `EwayBillProviderResolver.java`, `CompanyEwayBillConfigServiceImpl.java`, `CompanyEwayBillConfigResponse.java`, `EwayBillRepository.java`
- Test: `EWBT/application/gsp/RetryScheduleTest.java`, `EwayBillRecoveryJobTest.java`, `EwayBillServiceImplTest`

**Interfaces — Produces:**
- `static Optional<Instant> RetrySchedule.next(Instant firstFailedAt, int autoRetries, Instant now)`.
- `EwayBill EwayBillGspWorker.recover(UUID companyId, UUID billId)`.
- `EwayBill EwayBillService.retry(UUID id, boolean checkedOnPortal)`; the old `retry(UUID)` means `false`. Endpoint query parameter `checkedOnPortal`, default false.
- Repository: `List<BillRef> findDueForRecovery(Instant now, Instant stuckBefore, Pageable page)`, `record BillRef(UUID companyId, UUID billId)`; `int resumeAfterAccountFix(UUID companyId, Instant now)`.

Rules:
- `UNAVAILABLE` and `UNKNOWN` set `firstFailedAt` (if null) and `nextRetryAt`. `REJECTED` clears `nextRetryAt`. Success clears all retry fields.
- `UNKNOWN` Part-A: look up by document first. `UNKNOWN` Part-B: `findVehicle` first; found means success. Lookup unsupported or unanswered: `nextRetryAt = null`, and a person decides. This replaces the current "unsupported means raise again".
- `retry(id, true)` skips the lookup: the person has checked the portal.
- `ACCOUNT` sets the config's `blockedAt` and `blockedReason`. The resolver then refuses calls for that account without calling, with outcome `ACCOUNT`. Saving the account clears the block and calls `resumeAfterAccountFix`, which sets `nextRetryAt = now` on bills whose last outcome is `ACCOUNT`.
- Due: `FAILED` with `next_retry_at <= now`; `PART_A_PENDING` or `PART_B_PENDING` untouched for 5 minutes; `PART_A_GENERATED` with `part_b_wanted`. Companies with no GSP are skipped.

- [ ] **Step 1: Write the failing tests**
  - `RetryScheduleTest` with first failure at 10:00: retries 0, 1, 2 give now + 5, 15, 60 minutes; 3 and above give now + 3 hours; a time later than the next day 10:00 gives empty.
  - `timedOutBillIsFoundNotRaisedAgain` (with `FakeGsp.TIMEOUT_AFTER_SAVING`): after recovery `generateCalls()` is 1 and the bill holds the fake's number.
  - `unsupportedLookupWaitsForPerson`; `checkedOnPortalRaisesAgain`; `unknownPartBAlreadyOnBillIsSuccess`; `rejectedIsNeverRetried`.
  - `badLoginStopsAccount`: two bills, one provider call in total; saving the account clears the block and both become due.
  - `EwayBillRecoveryJobTest`: runs each bill inside its own company; one bill throwing does not stop the next; page size 50; a company with no GSP makes no call.
- [ ] **Step 2: Run** — Expected: compile FAIL.
- [ ] **Step 3: Implement.** `@Scheduled(fixedDelayString = "300000", initialDelayString = "120000")`, same shape as `RechargeReconciliationJob`.
- [ ] **Step 4: Run** `-Dtest='EwayBill*,RetrySchedule*,CompanyEwayBill*'` — Expected: PASS. Change `unknownPartANotFoundIsRaised` only if its provider does not declare lookup support.
- [ ] **Step 5: Commit** `feat(ewaybill): retry unreachable calls and stop on a bad login`

### Task 9: Expiry and extension

**Files:**
- Create: `EWB/application/gsp/EwayBillExpiryJob.java`, `EWB/domain/EwayBillExtendReason.java` (`NATURAL_CALAMITY, LAW_AND_ORDER, TRANSSHIPMENT, ACCIDENT, OTHERS`), `EWB/api/dto/ExtendEwayBillRequest.java`
- Modify: `EwayBillService.java`, `EwayBillServiceImpl.java`, `EwayBillGspWorker.java`, `EwayBillController.java`, `EwayBillRepository.java`, `AuditAction.java` (`EWAY_BILL_EXTENDED`)
- Test: `EWBT/application/gsp/EwayBillExpiryJobTest.java`, `EwayBillServiceImplTest`

**Interfaces — Produces:**
- `EwayBill EwayBillService.extend(UUID id, ExtendCommand command)`; `ExtendCommand(EwayBillExtendReason reason, String remarks, String place, String pincode, int remainingKm)`; `POST /api/v1/eway-bills/{id}/extend`.

- [ ] **Step 1: Write the failing tests** — `expiresEightHoursAfterValidity`: validity 7h59m ago stays `GENERATED`, 8h01m ago becomes `EXPIRED`; `unknownValidityNeverExpires`; `noGspCompanyUntouched`; `extendOnlyInWindow`: 9 hours before and 9 hours after are refused with the window in the message, 7 hours before succeeds and stores the new validity; `extendNeedsRemarks`; `remainingAboveDistanceRefused` (only when the bill's distance is known); `expiredRetryRefusedUnlessDiscarded`: remote `ACT` refuses with "extend it or cancel it on the portal", remote `DIS` raises a new Part-A.
- [ ] **Step 2: Run** — Expected: compile FAIL.
- [ ] **Step 3: Implement.** Hourly, `@Scheduled(cron = "0 10 * * * *")`. State comes from the pincode through `GstStateLookupPort`. A refused extension leaves the bill as it was. With no GSP, retry on an expired bill keeps today's behaviour.
- [ ] **Step 4: Run** — Expected: PASS.
- [ ] **Step 5: Commit** `feat(ewaybill): mark expired bills and extend validity`

### Task 10: Cancelling rules

**Files:**
- Modify: `EwayBillServiceImpl.java` (`cancel`)
- Test: `EwayBillServiceImplTest`

- [ ] **Step 1: Write the failing tests** — `raisedByAmboxCancelsWithin24Hours` calls the provider; `after24HoursRefused`: `partAGeneratedAt` 24h01m ago, no call, message contains `24 hours`; `typedNumberIsOnlyDetached`: account enabled, no provider call, status `CANCELLED`, remarks end with `Number entered by hand: cancel it on the portal too if it is not used.`
- [ ] **Step 2: Run** — Expected: FAIL.
- [ ] **Step 3: Implement** using `raisedByAmbox()`. A test bill follows the same rules.
- [ ] **Step 4: Run** — Expected: PASS. In `cancelCallsProviderWhenNumberIssued`, set `partAGeneratedAt`.
- [ ] **Step 5: Commit** `fix(ewaybill): cancel only bills we raised, within the allowed day`

### Task 11: Correct and retry

**Files:**
- Create: `EWB/api/dto/CorrectEwayBillRequest.java`, `EwayBillDetailResponse.java`, `EWB/application/command/CorrectEwayBillCommand.java`
- Modify: `EwayBillService.java`, `EwayBillServiceImpl.java`, `EwayBillController.java`, `EwayBillMapper.java`
- Test: `EwayBillServiceImplTest`

**Interfaces — Produces:**
- `GET /api/v1/eway-bills/{id}/detail`: every Part-A field, goods lines, `version`, and current preflight errors and warnings.
- `PUT /api/v1/eway-bills/{id}/part-a`: body `version`, document type, number, date, invoice value, distance; both parties' GSTIN, name, address, place, pincode, state code; `lines[]` (product, HSN, quantity, unit, taxable value, four rates). Saves, checks, then sends.
- `EwayBill EwayBillService.correct(UUID id, CorrectEwayBillCommand command)`.

- [ ] **Step 1: Write the failing tests** — `correctSendsNewData`: a rejected bill with a wrong pincode, corrected; the provider receives the new pincode and the bill is `PART_A_GENERATED`; `correctRefusedOnceNumbered`; `correctRefusedWhileCallRuns`; `correctRefusedWhenUnknown` (an unanswered Part-A must be looked up first); `staleVersionRefused`; `correctStillInvalidIsSavedNotSent`: errors returned, no call; `correctRecalculatesTotals`: taxable 100000 at IGST 18 gives 18000.00. `shipmentEditRefreshesWaitingBill`: an edit through `generatePartAForShipment` on a bill due for retry replaces its lines, resets the retry fields and sends the new data.
- [ ] **Step 2: Run** — Expected: compile FAIL.
- [ ] **Step 3: Implement,** reusing `applyTotals` and `replaceLines`.
- [ ] **Step 4: Run** — Expected: PASS.
- [ ] **Step 5: Commit** `feat(ewaybill): correct a refused bill and send it again`

### Task 12: Sandbox safety and connection test

**Files:**
- Modify: `EWB/infrastructure/EwayBillGspProperties.java` and `application.yml` (`app.ewaybill.allow-sandbox: ${EWAYBILL_ALLOW_SANDBOX:false}`; `true` in `application-local.yml` and `application-test.yml`), `CompanyEwayBillConfigServiceImpl.java`, `CompanyEwayBillConfigController.java`, `EwayBillProviderResolver.java`, `EwayBillGspWorker.java`, `EwayBillServiceImpl.java` (`toSnapshot`), `EwayBillResponse.java`, `EwayBillMapper.java`
- Test: `EWBT/application/CompanyEwayBillConfigServiceImplTest.java`, `EwayBillServiceImplTest`, `EwayBillProviderResolverTest`

**Interfaces — Produces:** `POST /api/v1/company-ewaybill-config/{id}/test` returning `{ok, message}`; `testBill` on `EwayBillResponse` and `EwayBillSnapshot`.

A named switch is used instead of the `prod` profile because the compose file's default profile is `dev`.

- [ ] **Step 1: Write the failing tests** — `sandboxCannotBeEnabledByDefault`: enabling a `SANDBOX` account is refused, saving it disabled is allowed; `resolverRefusesSandboxWhenSwitchOff`: no call; `sandboxBillIsMarked`: `testBill` true and snapshot number `TEST 123456789012`; `productionBillIsNotMarked`; `connectionTestHidesSecrets`: the message contains neither password nor client secret; `connectionTestOnBlockedAccount`: success clears the block.
- [ ] **Step 2: Run** — Expected: FAIL.
- [ ] **Step 3: Implement.** Dockets, manifests and lists read the snapshot, so they all show the `TEST` prefix.
- [ ] **Step 4: Run** — Expected: PASS.
- [ ] **Step 5: Commit** `feat(ewaybill): mark test bills and add a connection test`

### Task 13: Monitor and dispatch-warning endpoints

**Files:**
- Create: `EWB/application/EwayBillMonitorService.java`, `EWB/domain/EwayBillMonitorRow.java`, `EWB/api/EwayBillMonitorController.java`, `backend/src/main/resources/db/migration/V194__menu_eway_bill_monitor.sql`
- Modify: `EwayBillRepository.java`, `modules/manifest/application/ManifestService.java`, `ManifestServiceImpl.java`, `modules/manifest/api/ManifestController.java`
- Test: `EWBT/application/EwayBillMonitorServiceTest.java`, `EWBT/infrastructure/EwayBillMonitorIT.java`, `ManifestServiceImplTest`

**Interfaces — Produces:**
- `GET /api/v1/eway-bills/monitor?view=&branchId=&page=&size=`, `hasAuthority('EWAY_BILL_READ')`; row: `billId, shipmentId, shipmentNumber, shipmentStatus, consignorName, bookingBranchId, ewayBillNumber, status, validUntil, nextRetryAt, lastError, testBill`.
- `GET /api/v1/eway-bills/monitor/counts`: count per view, plus `accountBlockedReason`.
- `GET /api/v1/manifests/{id}/eway-bill-warnings`: list of `{shipmentNumber, reason}`.

| View | Contents (cancelled bills excluded) |
|---|---|
| `NEEDS_CORRECTION` | `FAILED`, no `next_retry_at` |
| `WAITING_RETRY` | `FAILED` with `next_retry_at` |
| `EXPIRING` | `GENERATED`, validity within 24 hours or passed, shipment not `DELIVERED`, `RETURNED` or `CANCELLED` |
| `NO_VEHICLE` | `PART_A_GENERATED` and either the shipment has left the branch, or Part-A is over 12 days old |
| `SHIPMENT_CANCELLED` | shipment `CANCELLED`, bill has a number |
| `ALL` | everything |

- [ ] **Step 1: Write the failing tests** — `branchUserSeesOnlyOwnBranch` (booking or delivery branch; another `branchId` is ignored), `adminMayFilterAnyBranch`, `unknownViewRefused`; IT: one bill per view appears only in its view and `ALL`, and never for another company. Manifest: `warnsForRequiredBillWithoutNumber`, `warnsForExpiredBill`, `noWarningWhenNotRequired`, `noWarningWithNumber`.
- [ ] **Step 2: Run** — Expected: compile FAIL.
- [ ] **Step 3: Implement** branch scoping as in `ShipmentShortageReportService`, and `V194` as in `V182`: code `eway-bill-monitor`, title `E-Way Bill Monitor`, icon `receipt_long`, route `/reports/eway-bills`, copied from the roles that hold `short-shipment-report`.
- [ ] **Step 4: Run** the unit tests — Expected: PASS. Run the IT if Docker is available; if not, run the same query checks on local MySQL and say so.
- [ ] **Step 5: Commit** `feat(ewaybill): monitor of bills that need attention`

### Task 14: Monitor page, correct and extend

**Files:**
- Create: `FE/features/reports/eway-bill-monitor.ts`, `eway-bill-monitor.util.ts`, `FE/features/shipment/components/eway-bill-correct-dialog.ts`, `eway-bill-extend-dialog.ts`
- Modify: `FE/app.routes.ts`, `FE/core/navigation/navigation.config.ts`, `FE/core/models/shipment.model.ts`, `FE/features/shipment/eway-bill.service.ts`, `shipment-view.ts`
- Test: `eway-bill-monitor.util.spec.ts`, `eway-bill-monitor.spec.ts`, `eway-bill-correct-dialog.spec.ts`

**Interfaces — Produces:** `type MonitorView`; `actionsFor(row): ('CORRECT'|'RETRY'|'EXTEND'|'CANCEL')[]`.

- [ ] **Step 1: Write the failing tests** — `actionsFor`: failed without a number gives correct and retry; failed with a number gives retry; validity within 8 hours either side gives extend; cancelled shipment with a number gives cancel. Page: shows counts on tabs, `Next try 3:15 pm` for a waiting row, `Validity unknown` when blank, a `TEST` tag, and a red banner with the reason when the account is blocked. Dialog: shows server errors beside their field; adds and removes lines; does not close on an error.
- [ ] **Step 2: Run** the three specs — Expected: FAIL (files missing).
- [ ] **Step 3: Implement** on the layout of `short-shipment-report.ts`, with the same roles and CSV export. When retry is refused because the result is unknown, ask `Have you checked the portal, and is there no bill for this invoice?` and only then send `checkedOnPortal=true`. Shipment view gets Correct and Extend.
- [ ] **Step 4: Run** the specs, `src/app/core/navigation`, and `npx tsc --noEmit -p tsconfig.app.json` — Expected: PASS, clean.
- [ ] **Step 5: Commit** `feat(ewaybill-ui): monitor page with correct, retry and extend`

### Task 15: Settings screens

**Files:**
- Create: `FE/features/settings/components/ewaybill-consignors.ts`, `FE/features/settings/ewaybill-consignor.service.ts`
- Modify: `settings-page.ts`, `components/ewaybill-gsp-config.ts`, `ewaybill-config.service.ts`, `FE/core/config/api-endpoints.ts`
- Test: `ewaybill-consignors.spec.ts`, `ewaybill-gsp-config.spec.ts`

- [ ] **Step 1: Write the failing tests** — list shows GSTIN, name, `Authorised on 21 Dec 2026` or `Not authorised`, and `E-invoice`; ticking authorised without a date blocks Save; an invalid GSTIN shows `gstinError`. GSP card: Test connection shows the message, is disabled while the card has unsaved changes, and a blocked account shows its reason.
- [ ] **Step 2: Run** — Expected: FAIL.
- [ ] **Step 3: Implement.** Under the list: `Bills are made automatically only for customers ticked here. Keep their written authorisation on file.`
- [ ] **Step 4: Run** the specs and `tsc` — Expected: PASS, clean.
- [ ] **Step 5: Commit** `feat(settings-ui): authorised e-way bill customers and connection test`

### Task 16: Warning at dispatch

**Files:**
- Create: `FE/shared/utils/eway-bill-warning.util.ts`
- Modify: `FE/features/hub-operations/hub-manifest-dispatch.ts:527`, `FE/features/shipment-movement/trip-hire-challan.ts:671`, the manifest service used by both
- Test: `eway-bill-warning.util.spec.ts`, `hub-manifest-dispatch.spec.ts`

- [ ] **Step 1: Write the failing tests** — no warnings dispatches with no question; two warnings ask `2 shipments have no valid E-Way Bill` listing their numbers, `Dispatch anyway` proceeds, Cancel does not; a failed warnings request does not stop dispatch; more than 10 are listed as the first 10 and `and 3 more`.
- [ ] **Step 2: Run** — Expected: FAIL.
- [ ] **Step 3: Implement** with the existing confirm dialog, before any vehicle or removal call is made.
- [ ] **Step 4: Run** the specs — Expected: PASS.
- [ ] **Step 5: Commit** `feat(dispatch-ui): warn when a shipment has no valid e-way bill`

### Task 17: Whole-system check and notes

**Files:**
- Modify: `MEMORY/modules/eway-bill.md`, `MEMORY/CHANGELOG.md`, `.env.example` (`EWAYBILL_ALLOW_SANDBOX`)

- [ ] **Step 1:** Full suites: `cd backend && mvn -q -o test`; `cd frontend && npx ng test --watch=false`; `npx ng build --configuration production` — Expected: 0 failures, build succeeds.
- [ ] **Step 2:** On MySQL 8.0 with a database at `V192` holding sample shipments and bills, start the new jar — Expected: `V193`, `V194` applied, health `UP`, existing bills unchanged.
- [ ] **Step 3:** In the running app with no GSP account: book above the limit with and without a typed number, dispatch, retry — Expected: same results as `main`.
- [ ] **Step 4:** Click through the monitor, correct dialog, settings and dispatch warning in a browser as admin and as a branch user.
- [ ] **Step 5:** Update the notes, removing the old "still open" points now done, and list what remains: GSP transport, sandbox tests, pilot, one bill per invoice.
- [ ] **Step 6: Commit** `docs(ewaybill): automatic e-way bill notes`

## Not in this plan

The chosen GSP's transport and factory, sandbox tests and the one-customer pilot. They need the GSP's documentation and get their own short plan.

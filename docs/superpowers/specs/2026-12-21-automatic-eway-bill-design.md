# Automatic E-Way Bill (Part-A and Part-B) — Design

Date: 2026-12-21
Status: approved by the owner, 2026-12-21

Labels used below: **[Decided]** the owner chose it. **[Proposed]** my call, open to change.
**[NIC]** published at https://docs.ewaybillgst.gov.in/apidocs/ (v1.03, read 2026-12-21).
**[Confirm]** needs an answer from the GSP or the GST adviser.

## Intent

Staff should not have to open the government portal for a normal shipment. Booking raises
Part-A and stores the number. Dispatch sends the vehicle (Part-B). When something fails, Ambox
retries what can be retried and shows staff what they must correct.

## Decisions already made

- **[Decided]** Fully automatic, through an API. This needs a paid GSP. Manual portal upload is
  not being built.
- **[Decided]** The company raises bills as **transporter**, with its own GSTIN.
- **[Decided]** One GSTIN for all states.
- **[Decided]** Build everything except the GSP connection now (option A below).
- **[Decided]** Automatic for single-invoice bookings only.
- **[Decided]** Dispatch without a valid bill: warn and allow.
- The GSP is not chosen. No real bill can be raised until it is.

## Goals

- A booking that needs a bill gets a number without anyone typing one.
- Dispatch completes the bill, including when Part-A finishes after dispatch.
- No duplicate bills, and no valid bill marked failed because of our own mistake.
- A person can see every bill that needs attention, and correct it in Ambox.
- With no GSP account enabled, Ambox behaves exactly as it does today.

## Non-goals

- Consolidated bills, multi-vehicle movement, closure and rejection.
- Rail, air and ship. Road only.
- E-invoicing (IRN) on behalf of customers.
- Automatic Part-B for the last-mile delivery vehicle (DRS / Out For Delivery).
- State-specific value limits. The existing single company threshold stays.

## What would make this a failure

- Raising a bill the customer did not authorise.
- A sandbox number printed on a real consignment.
- Goods moving while Ambox shows a bill as complete when it is not.

## Limits that automation cannot remove

1. **E-invoice customers.** NIC refuses an API-made bill for a B2B tax invoice when the
   supplier is enabled for e-invoicing (error 720) [NIC]. The bill must come from their
   e-invoice. For these customers, staff type the number at booking and Ambox automates only
   Part-B. The customer must name our GSTIN as transporter, or Part-B is refused [NIC].
2. **Authorisation.** Our understanding is that a transporter needs the registered customer's
   authorisation to file Part-A for them [Confirm: GST adviser].
3. **Extension.** Extending validity needs a true reason and the current location, so a person
   must start it.

## What exists today

- Booking prepares the bill; `EwayBillCallScheduler` runs after commit; `EwayBillGspWorker`
  claims the bill, calls the provider and logs the call. Dispatch does the same for Part-B.
- `EwayBillProviderResolver` picks the GSP account. Accounts are entered in Settings.
- A number typed by hand makes the bill `GENERATED` at once.
- `EwayBillGspProvider` ("GENERIC") uses guessed field names and matches no real API.

Gaps found while reading the code:

- **Dispatch before Part-A finishes loses the vehicle.** Dispatch only picks up
  `PART_A_GENERATED` and `GENERATED` bills. A pending bill never gets Part-B.
- **A failed first leg blocks the second.** A bill whose Part-B failed is skipped by the next
  dispatch, even with a new vehicle.
- **Part-B lacks required fields:** from-place, from-state, reason code and reason text [NIC].
- **Validity is lost.** It comes back in the Part-B reply, but `PartBResult` cannot carry it.
- **Refused and unreachable look the same,** so nothing can safely retry on its own.
- **Extra invoices get no bill.** A shipment with several invoices gets a bill for one only.
- **Cancelling a shipment leaves its bill active.**
- **Retry on an expired bill raises a new one.** NIC refuses a second bill for the same document.
- Nothing restarts bills left pending by a server restart, and there is no list of problem bills.

## Approaches

- **A. Everything except the GSP connection now (chosen).** Tested against a fake GSP. Some
  rework is likely once the real API is seen, but no waiting, and changing GSP stays cheap.
- **B. Wait for the GSP account.** Least rework, but nothing moves until sign-up.
- **C. Bulk files uploaded to the portal.** No GSP fee, but staff still do the uploads.
  Ruled out: the owner wants it automatic.

## Design

### 1. Who gets an automatic Part-A [Proposed]

New table `eway_bill_consignors`, one row per company and customer GSTIN: name, `authorised`
with date and note, `e_invoice_enabled`. Admin screen under Settings.

At booking, when a bill is required and no number was typed:

| Sender | Result |
|---|---|
| Registered, authorised, not e-invoice | Part-A raised automatically |
| Registered, e-invoice, document is a tax invoice | Number must be typed |
| Registered, not authorised or not listed | Number must be typed |
| Unregistered (URP) | Part-A raised automatically [Confirm: GST adviser] |

"Must be typed" refuses the booking with the reason. If NIC returns 720, the bill fails with a
clear message and the customer is marked e-invoice.

This list is also the rollout control: authorise one customer first, then more.
All of section 1 applies only when a GSP account is enabled.

### 2. Government format

A new `NicEwayBillFormat` turns a bill into NIC's fields. GSPs generally pass this format
through, so the adapter should only add login, addresses and reply parsing [Confirm: GSP].

- Codes: document `INV BIL BOE CHL OTH`; supply `O I`; sub-supply 1–12; transaction 1–4;
  mode road 1; vehicle `R O`; cancel reason 1–4. Units already match NIC's list.
- Dates `dd/MM/yyyy`. Reply times are read as India time and stored in UTC.
- Unregistered party is sent as `URP`.
- Part-A sends `transporterId` and leaves vehicle, mode and transport document blank [NIC].
- Distance: the typed value, or `0`, which asks NIC to use its own pincode distance [NIC].
- Long names and addresses are cut to NIC's limits. Addresses split over two lines of 120.
- Bill numbers are handled as text, 12 or 14 digits.

Only `REGULAR` transactions are automatic in this version. Other types need addresses Ambox does
not store, so staff type the number.

### 3. Checks before sending

`EwayBillPreflight` returns every problem at once, in plain words with the field name.

- Document number up to 16 characters, using only letters, digits, `-` and `/`.
- Document date not in the future and not older than 180 days.
- Both pincodes six digits; both state codes present. A valid GSTIN, or URP.
- At least one goods line, at most 250; not only service codes (99); HSN and taxable value on
  every line.
- Same state: CGST and SGST. Different states: IGST.
- Taxable value plus tax not above the invoice value, with ₹2 grace. **Warning only**, because
  NIC relaxes this for some HSNs.
- Tax rates are **not** checked against a list. NIC's published list may lag rate changes, so
  NIC decides.

It runs at booking and before each send. With a GSP account enabled, errors refuse the booking,
as a missing HSN does today. Without one, today's rules stand.

### 4. Part-B

- `triggerPartBForShipments` also receives the manifest's booking branch. From-place is the
  branch city. From-state is the GST state code for the branch's pincode, through the existing
  `GstStateLookupPort`. If none is found, the bill fails with "check the branch's pincode".
- Reason: `4 First Time` for the first vehicle, then `2 Due to Transshipment`.
- The vehicle number is stripped of spaces and dashes, and checked against NIC's formats.
- **The vehicle is remembered.** Dispatch stores it, with from-place and state, on any live bill,
  whatever its stage, and sets `part_b_wanted`. When Part-A succeeds and the flag is set, Part-B
  is sent straight away. A bill that failed earlier is picked up too.
- Validity from the reply is saved. If the reply has none, it stays blank and shows as unknown.
- Dispatch still never fails because of a bill. The dispatch screen first lists shipments whose
  required bill has no number, and staff confirm to go on. **[Decided: warn, do not block]**

### 5. Automatic retry

`PartAResult` and `PartBResult` say which kind of failure it was, and the adapter sets it.

| What happened | What Ambox does |
|---|---|
| Never reached the GSP, or GSP/NIC is down | Retry after 5, 15 and 60 minutes, then every 3 hours; stop 24 hours after the first failure |
| No answer (may have gone through) | Look it up first; resend only if not found |
| Refused for bad data | No retry; staff correct it |
| Refused for login or account | Stop all calls on that account and alert the admin |

For Part-B the lookup reads the bill and checks whether our vehicle is already on it. If lookup
is unsupported or also gets no answer, the bill waits for a person. This replaces today's
behaviour, where an unsupported lookup leads straight to a second Part-A.

`EwayBillRecoveryJob` runs every 5 minutes across companies, up to 50 bills a run, using the same
`CompanyContext.runAs` pattern as `RechargeReconciliationJob`. It handles due retries, bills
left pending, and claims that went stale. The existing claim step prevents double calls.

### 6. Expiry

An hourly job:

- Marks bills `EXPIRED` once validity plus the 8-hour extension window has passed.
- Lists bills expiring within 24 hours whose shipment is not delivered.
- Warns when Part-A is over 12 days old without Part-B. NIC discards it at 15 days [NIC].

An **Extend** button asks for the reason, current place, state, pincode and remaining distance.
It works from 8 hours before to 8 hours after expiry [NIC]. Retry on an expired bill no longer
raises a new one, unless NIC reports the old one as discarded.

### 7. Cancelling

- Only bills Ambox raised can be cancelled through the API, within 24 hours [NIC]. After that the
  button explains why it is not possible.
- A typed number belongs to the customer. Ambox only detaches it, and says the customer must
  cancel it on the portal.
- Cancelling a shipment does not cancel its bill silently. The bill goes on the monitor as
  "shipment cancelled, bill still active", with a Cancel button.

### 8. Screens

**E-Way Bill Monitor** (Reports menu; existing `EWAY_BILL_READ` permission): needs correction,
waiting for retry, expiring soon, Part-A without vehicle, shipment cancelled, all. Shows shipment,
customer, branch, number, validity and reason. Branch users see only their branch; the current
list has no branch filter, so one is added.

**Correct and retry** (from the monitor and shipment view): edits document, parties, pincodes,
states and goods lines of a bill that has no number yet, runs the checks, and sends. It changes
the bill's own copy, not the shipment.

**Settings:** consignor list (section 1). The GSP account screen gains a **Test connection** button.

### 9. Safety

- **Sandbox bills are marked.** New `test_bill` flag, set from the account's mode. They show
  "TEST" everywhere and never print as a valid number. Sandbox
  accounts are refused unless the server sets `EWAYBILL_ALLOW_SANDBOX`, which is off by default.
- Off switch: disabling the GSP account stops all calls at once.
- Secrets stay encrypted, and are never logged. `EwayBillPayloadMasker` covers the new fields.
- Calls carry customer GSTINs, names and addresses to the GSP, which bill filing requires.

### 10. Several invoices in one booking [Decided]

Version 1 automates bookings with **one** invoice. With more than one, Ambox refuses to raise a
partial bill and asks staff to handle it on the portal. One bill per invoice changes booking,
dispatch and printing, so it is a separate piece of work.

### 11. Database

One forward-only migration, next free number (`V193` today): table `eway_bill_consignors`; on
`eway_bill`: `part_b_wanted`, `dispatch_from_place`, `dispatch_from_state_code`, `next_retry_at`,
`first_failed_at`, `auto_retries`, `test_bill`; on `company_ewaybill_config`: `blocked_at`,
  `blocked_reason`. All nullable or defaulted, so existing rows need no backfill. A second small
  migration adds the monitor's menu row.

## Order of work

1. Dispatch gaps, Part-B fields and validity (sections 4 and part of 5).
2. NIC format and checks (2, 3), consignor list (1).
3. Recovery and expiry jobs, cancel and extend (5, 6, 7).
4. Monitor, Correct and retry, Settings (8), safety marks (9).
5. **After the GSP is chosen:** its adapter, sandbox tests, then a pilot with one customer.

Steps 1–4 can be released with no GSP account and change nothing for staff until one is enabled,
except that the monitor appears.

## Testing

- Unit tests written first for format, checks, retry timing and each status change.
- A fake GSP (JDK `HttpServer`, no new library, test code only) that succeeds, refuses, times
  out after acting, goes down and rejects login. It cannot run in the real application.
- Races: dispatch during Part-A, two workers on one bill, server stopped mid-call.
- A check that behaviour with no GSP account is unchanged.
- Migration run on MySQL 8.0, production's version.
- A fake GSP proves our logic only. Real acceptance is shown by sandbox tests in step 5.

## Before going live

- GSP confirms: Part-A as transporter, 14-digit numbers, lookup calls, IP approval, price.
- GST adviser confirms: customer authorisation wording, unregistered senders, and whether the
  last-mile vehicle needs Part-B.
- Current `main` is deployed to production first.

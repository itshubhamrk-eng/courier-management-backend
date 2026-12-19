# Parent customer for business customers — design

Status: draft for approval · 2026-12-19

## Intent

Some business customers are one group under a head account (a head office with branch
accounts, a brand with several shipping points). Staff want to link those accounts to one
parent and then see the whole group's shipments and customers together, filtered by the
parent, in the shipment and customer reports.

## Goals

- A business customer can have one parent business customer.
- The link can be set from either side:
  - **Child side:** a "Parent customer" picker on the business customer create / edit form
    (clear it to unlink).
  - **Parent side:** a "Child customers" section on the parent's customer view page that
    lists the children, has **"Add child customers"** (searchable multi-select of business
    customers, save once), and a remove action per child.
- The customer list can be filtered by parent.
- These reports can be filtered by parent customer:
  - Booking
  - Delivery
  - Cancelled Orders
  - Shipment Exception
  - Shipment Summary
  - Short Shipment
  - Bulk Tracking
  - Customer Report

  Picking a parent shows the parent's own shipments (or customer row) **plus all its
  children's**.

## Non-goals (decided)

- **No rate changes.** Each child keeps its own pricing zones and rate card; nothing in
  customer pricing, freight calculation or booking reads the parent.
- **No parent filter on branch / money reports:** DRS, THC, Commission, Finance, Vendor
  Audit, Branch Report.

## Non-goals (my call, say if wrong)

- Customer Excel import does not get a parent column (set links in the UI).
- No combined parent invoice or billing; customer billing is unchanged.
- No parent on Individual customers.

## Rules (my call)

- Only BUSINESS customers can be a parent or a child.
- One level only: a customer that has a parent cannot have children, and a customer with
  children cannot be given a parent. No loops are possible.
- A customer has at most one parent. Adding a child that already has another parent
  asks for confirmation in the UI, then moves it.
- A customer cannot be its own parent; parent and child must be in the same company
  (tenant isolation as everywhere else).
- Deactivating a parent leaves the links as they are; a parent filter still finds its
  children. A deleted (soft-deleted) parent's links are cleared.
- Changing a customer from BUSINESS to INDIVIDUAL is refused while it has a parent or
  children.

## Approaches considered

1. **Group resolved from the customer link when a report runs (chosen — my call after
   two asks; you can still switch).** `customers.parent_customer_id`. A parent filter
   means "shipments whose `business_customer_id` is the parent or any customer whose
   parent is it", resolved at query time.
   - No change to shipments and no backfill.
   - The group always matches what the customer screens show.
   - Trade-off: moving a child to another parent moves its past shipments with it in
     reports.
2. **Parent snapshotted onto each shipment at booking.** History never changes. Needs a
   new shipment column, booking change and a backfill; shipments booked before a link
   existed stay outside the group unless backfilled. More work for a guarantee nobody
   asked for.

## How (decided so far)

- **Database:** one migration adds `customers.parent_customer_id` (`BINARY(16)` NULL,
  FK to `customers.id`, index `(company_id, parent_customer_id)`).
- **Customer API:**
  - Create / update requests accept `parentCustomerId`.
  - Responses carry `parentCustomerId`, `parentCustomerName` and a `childCount`.
  - New: `GET /customers/{id}/children`, `POST /customers/{id}/children` (body: list of
    customer ids, adds them all or none), and `DELETE /customers/{id}/children/{childId}`.
  - `GET /customers` gains `parentCustomerId` (that parent plus its children).
- **Shipment search** (`ShipmentCriteria`, used by `GET /shipments` and its summary, which
  six of the reports share) gains `parentCustomerId`. Short Shipment's endpoint gains the
  same parameter.
- **Reports UI:** one shared "Parent customer" picker, listing only customers that have
  children, added to the filter bar of the eight reports and carried into their exports.

## Left to the builder

- Exact component reuse for the pickers (existing `app-autocomplete` / select).
- Permission names: the same as editing a customer.
- Audit entries for link changes: use the existing customer-updated audit.

## Not verified yet

- The new migration has not been run against MySQL, which has been true of every recent
  migration here.

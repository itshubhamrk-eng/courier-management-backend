# Shipments — tick map

Which box on which menu allows which shipment action. Reference for the Shipments switch
(plan `2026-12-12-permission-ticks-foundation-and-shipments.md`, Tasks 8–10).

## Menus

| Menu code | Screen |
|---|---|
| `booking` | Shipment Booking |
| `quick-booking` | Quick Booking |
| `business-booking` | TBB Customer Booking |
| `consignment-booking` | Consignment Booking (Hub Operations) |
| `shipment-search` | Shipment Search (list, view, edit, cancel, export) |
| `track` | Track Shipment |

## Boxes

| Action | Box | Server check after the switch | Before the switch |
|---|---|---|---|
| Open the screen / see it in the sidebar | **Read** on that menu | sidebar + route guard | role's assigned menus, else built-in rule |
| Book a shipment, price preview | **Create** on any of the four booking menus | `@ticks.canAny('booking:CREATE','quick-booking:CREATE','business-booking:CREATE','consignment-booking:CREATE')` | `hasAuthority('SHIPMENT_CREATE')` |
| Edit a shipment, add a document | **Update** on `shipment-search` | `@ticks.can('shipment-search','UPDATE')` | admin / branch manager / operator, or `SHIPMENT_UPDATE` |
| Cancel a shipment | **Delete** on `shipment-search` | `@ticks.can('shipment-search','DELETE')` | admin / branch manager / operator, or `SHIPMENT_DELETE` |
| Export the shipment list (Excel / CSV) | **Download** on `shipment-search` | none: the export is built in the browser; the button follows the tick | anyone who could open the list |
| Print (docket, label) | follows **Read** | — | — |

## Deliberately not switched in this plan

| Methods | Why | Stays as |
|---|---|---|
| Every read (`getById`, `getByTrackingNumber`, `search`, `getCharges`, `timeline`, lookups by id …) | Used by manifests, delivery, wallet, reports and the driver app, which are not on ticks yet. Tightening them now would break those screens. | as today (`isAuthenticated()`; `search` = `SHIPMENT_READ` or `REPORT_READ`) until the last module that uses them is switched |
| Rate-per-kg change, payment-mode change, commission credit | Admin-only today. Putting them under Update would hand them to branch managers and operators. | `hasRole('COMPANY_ADMIN')` |
| Manifest attach / detach / dispatch, in-scan, delivery run, deliver, failed delivery, status override, POD and image uploads | Belong to the Manifests, Hub Operations and Movement plans. | their current checks |

## Seed (`V178__shipment_tick_seed.sql`)

Sets the ticks to what each role and user can really do today, so nothing changes at the switch:

- role, Create on the four booking menus: the role holds `SHIPMENT_CREATE`;
- role, Update / Delete on `shipment-search`: the role holds `SHIPMENT_UPDATE` / `SHIPMENT_DELETE`, or is a company admin or branch manager;
- role, Read: kept as assigned; a built-in role with no assigned menus gets the built-in rule (booking screens with `SHIPMENT_CREATE`, Shipment Search with `SHIPMENT_READ`); Track for everyone;
- role, Download on `shipment-search`: wherever Read is ticked;
- user: a box is stored only where the user really differs from their roles (a granted or revoked `SHIPMENT_*` permission, or the old operator / branch-manager login tier); an unticked Read stays unticked;
- boxes that said something the system did not do are listed in `tick_switch_report` and then corrected.

Checked on a copy of the local database plus synthetic users: book / edit / cancel is identical before and after for every non-admin user.

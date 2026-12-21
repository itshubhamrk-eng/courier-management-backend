# Menu ticks: "assigned means it works" — amendment

Date: 2026-12-21. Status: awaiting owner approval.
Amends: `docs/superpowers/specs/2026-12-12-permission-ticks-design.md` (the base design).
Everything in the base design stands unless this document changes it.

## Intent and why

The owner assigns menus to staff on the Role and User Permissions screens and expects that to
be the whole story: if a menu is ticked, it shows in the sidebar, the page opens, and every
action its boxes allow works. On prod (2026-12-21) this failed twice:

- Sameer Welkar (Ops Mng, no branch) and Nikita Gaikwad (Finance User, no branch) had the
  Finance pages unticked personally, so Finance vanished although the role had it.
- With Finance ticked, Sameer still got "permission denied": the wallet service only lets a
  `COMPANY_ADMIN` pick a branch, and he has none. (Stopgap shipped in `5bd8467`: a Finance
  User may read any branch's wallet.)

The base design already makes ticks decide; only Shipments / booking is switched so far
(`/me/ticks` `switchedMenus`: booking, business-booking, consignment-booking, quick-booking,
shipment-search, track). This amendment records the owner's decisions of 2026-12-21 and
reorders the rollout.

## Owner decisions (2026-12-21)

1. **Ticks are the only gate.** For a switched menu: ticked READ = in the sidebar and the page
   opens; the server allows each action its box allows. No separate role check on the page or
   the server. (Same as base §4/§6; restated because it is the goal.)
2. **The person's ticks beat the role's.** Unchanged from base §2 (tri-state user override).
3. **Each box means what it says**, including money: **UPDATE on `branch-wallet` allows manual
   credit and debit**, which today is `COMPANY_ADMIN` only.
4. **Whose data — changed from base non-goal "branch scope does not change".**
   - A user **placed at a branch** (placement, or the branch they manage) sees and acts on
     **only that branch's** data, as now.
   - A user with **no branch** (company-level staff) sees and acts on **every branch** of the
     company, and picks one where the page needs a single branch (e.g. Branch Wallet).
   - This replaces the role-based "admin may name any branch" rules inside services
     (e.g. `WalletServiceImpl.resolveBranchForRead/Write`, `isAdmin`), module by module as each
     switches. Hub/partner logins are unaffected (see 7).
5. **The permission screens are trusted — base §8a's new guard rails are dropped.**
   Whoever holds the ticks for `users`, `roles`, `permissions` / `user-permissions` may change
   anyone's ticks and roles, **including their own**, and may grant boxes they do not hold.
   Who may save role ticks is therefore the `roles` menu's UPDATE tick (not `COMPANY_ADMIN`
   only); user ticks, the `user-permissions` UPDATE tick (branch scope per decision 4).
   The owner accepts that holding these menus is effectively admin.
6. **Admins keep everything.** `COMPANY_ADMIN`, `SUPER_ADMIN`, platform admin always pass
   (base §4, lock-out guard §8). Unchanged.
7. **Hub and partner narrowing stays** (base §8b): a hub login still sees only hub screens,
   a partner only its own. These are kinds of login, not menu choices.
8. **Nobody loses access on switch-over** (base §3): before a group switches, its roles'
   ticks are seeded from what the role can do today. Roles that today have no menus assigned
   (sidebar driven by built-in role rules) are seeded too.

## Approaches (decided 2026-12-21)

- **Group by group, Finance first — chosen.** One sidebar group per release, same mechanism
  as the booking switch; each tested, pushed and deployed alone; seeded first. Small, checkable
  on prod, reversible. Finance first because it is what failed.
- All remaining groups in one change (~400 checks, one deploy) — rejected: too large to review;
  one missed label hits the whole company at once.
- Quick patch "a ticked menu also passes role checks" — rejected: two systems forever, screen
  and server can still disagree, and unticking would not remove access the role still gives.

## Rollout order (replaces base §7 order; per-group steps unchanged)

Done: Shipments / booking.
1. **Finance** — branch-wallet, wallet-transactions, topup-requests, wallet-recharge-report
   (and finance-reports under Reports, since it reads wallet data).
2. Operations (manifest, dispatch, receive, delivery, pending-delivery, out-for-delivery, DRS,
   POD).
3. Hub Operations.
4. Customers / TBB / Billing.
5. Masters & Rate Master.
6. Reports.
7. Administration (users, roles, permissions, settings) — carries decision 5.
8. Remaining groups (Follow-ups, Ticket Support, MSRTC, Vendor Management, Communication).
9. Cleanup: retire `permissions` / `role_permissions` / `user_permission_overrides` paths and
   the frontend `canAccess` role rules once nothing reads them.

## Finance group specifics (first release)

- Menus: `branch-wallet`, `wallet-transactions`, `topup-requests`, `wallet-recharge-report`.
- READ: view wallet, summary, transactions, top-up list, recharge report.
- CREATE: recharge (Razorpay order + verify), raise a top-up request.
- UPDATE: manual credit, manual debit, approve / reject top-up, recharge-report re-check.
- DOWNLOAD: CSV export, receipts.
- Scope per decision 4; the branch picker shows for any no-branch user with READ.
- `company-summary` (all branches) needs READ on `finance-reports` or `branch-wallet` and a
  no-branch user (or admin).
- Hubs still have no wallet (unchanged).

## Goals / non-goals / anti-goals

- Goal: after each group switches, "ticked = works, unticked = gone" holds for that group on
  screen and server.
- Non-goal: new tick types; changing hub/partner narrowing; changing tenant isolation.
- Anti-goals: anyone losing access on switch-over day; an admin locked out; a visible button
  the server refuses; a server action left open to everyone because a label was forgotten.

## Left to the builder

Same as base "Left to the builder", plus: exact menu for each Finance endpoint where two pages
share one (pick the page that calls it; `canAny` where both do), and the seeding source for
roles with no assigned menus (current role rules in `navigation.config.ts` + server checks).

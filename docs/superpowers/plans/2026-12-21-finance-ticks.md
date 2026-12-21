# Finance on ticks — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Switch the Finance group (Branch Wallet, Wallet Transactions, Top-up Requests, Recharge Report, Finance Report) to permission ticks, so a ticked box works on screen and server with no other role check, and company-level staff with no branch reach every branch.

**Architecture:** Same mechanism as the Shipments switch (commits `c76d0b4`, `6a4262c`, `372ca2d`, `9d30e94`): record today's access as a checked-in baseline, seed `role_menu` / `user_menu_grants` by Flyway so access is unchanged, add the menu codes to `SwitchedMenus`, replace role checks with `@ticks.can` / `@ticks.canAny`, and move the screens to `tickGuard` and `PermissionService.can`. Branch reach becomes "no own branch ⇒ all branches" in the two wallet services, and `/me/ticks` reports it so the screens agree.

**Tech Stack:** Spring Boot, Spring Security `@PreAuthorize` with the `@ticks` bean, Flyway (MySQL), JUnit 5 / AssertJ / Mockito; Angular 20, Vitest.

**Spec:** `docs/superpowers/specs/2026-12-21-menu-ticks-amendment-design.md` (amends `docs/superpowers/specs/2026-12-12-permission-ticks-design.md`). Read both.

## Global Constraints

- Menus switched by this plan, exactly: `branch-wallet`, `wallet-transactions`, `topup-requests`, `wallet-recharge-report`, `finance-reports`.
- Tick actions: `CREATE, READ, UPDATE, DELETE, DOWNLOAD` (`TickAction`). Print follows READ.
- `COMPANY_ADMIN`, `SUPER_ADMIN`, platform admin pass every tick (already in `Ticks`/`TickServiceImpl`). Recharge keeps its explicit exclusion of `SUPER_ADMIN` and `PLATFORM_ADMIN` (a platform operator must never move a company's money).
- Branch reach (spec decision 4): a user with an own branch (placement, else managed branch) reaches only that branch; a user with none reaches every branch of their company and must name one where one is needed. Applies to non-admins and admins alike.
- System postings stay as they are: `getOrCreateForBranch`, `periodSummary*`, `transactionsBetween`, `settleFromWebhook`, `markRechargeFailed`, `reconcileRecharge`, `debitFor*`, `creditFor*`, `creditCommission`, `reverseForShipment`, `refundBookingDebit`, `repostShipment`, `walletNotApplicable`, and `getForBranch` / `summarise` **at the service** (the dashboard and booking summary call them). Their gates do not change.
- Nobody's access changes on the day of the switch (base spec §3), except: a non-admin with no branch now reaches all branches (intended, decision 4).
- Flyway: next free version on `origin/main` is **V193**. Before committing the migration, re-check `origin/main` and the open branches (`fix/flow-wrong-data`, `fix/manifest-received`, `fix/wallet-concurrent-credit`) for V193 and take the next free number if it is used.
- Hub branches still have no wallet; hub and partner sidebar narrowing (`HUB_HIDDEN`, `PARTNER_GROUPS`) unchanged.
- Commit style: `feat(permissions): …`, body ends with `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`. Update `MEMORY/CHANGELOG.md` in each commit (newest first, after the "**Update this file at the end of every task.**" line).

## Tick map (the decisions every task uses)

| Action | Endpoint / service method | Check after the switch |
|---|---|---|
| View wallet, summary | `GET /branch-wallet`, `GET /branch-wallet/summary` (controller) | `@ticks.canAny('branch-wallet:READ','wallet-transactions:READ','finance-reports:READ')` |
| View transactions | `GET /branch-wallet/transactions` (controller) | `@ticks.canAny('branch-wallet:READ','wallet-transactions:READ')` |
| All-branch summary | `GET /branch-wallet/company-summary` (controller) + `WalletServiceImpl.companySummary` | controller `@ticks.canAny('finance-reports:READ','branch-wallet:READ')`; service keeps no role check but refuses (`ForbiddenException`) a caller who does not reach all branches |
| Recharge report list | `WalletServiceImpl.searchRechargeAttempts` | `@ticks.can('wallet-recharge-report','READ')` |
| Recharge report re-check | `WalletServiceImpl.checkRechargeAttempt` | `@ticks.can('wallet-recharge-report','UPDATE')` |
| Recharge (open order, complete) | `WalletServiceImpl.openRecharge`, `completeRecharge` | `@ticks.can('branch-wallet','CREATE') and !hasRole('SUPER_ADMIN') and !hasRole('PLATFORM_ADMIN')` (use the `Roles` constants) |
| Manual credit | `WalletServiceImpl.credit` | `@ticks.canAny('branch-wallet:UPDATE','topup-requests:UPDATE')` (top-up approval credits through it) |
| Manual debit | `WalletServiceImpl.debit` | `@ticks.can('branch-wallet','UPDATE')` |
| Raise top-up, upload proof | `WalletTopupRequestServiceImpl.create`, `uploadProofImage` | `@ticks.canAny('branch-wallet:CREATE','topup-requests:CREATE')` |
| List / view top-ups | `WalletTopupRequestServiceImpl.search`, `getById` | `@ticks.canAny('topup-requests:READ','branch-wallet:READ')` |
| Approve / reject top-up | `WalletTopupRequestServiceImpl.approve`, `reject` | `@ticks.can('topup-requests','UPDATE')` |
| Export CSV, receipt | built in the browser | screen only: button needs DOWNLOAD on that menu |

Write this table into `docs/superpowers/plans/finance-tick-map.md` in Task 1, in the same shape as `shipment-tick-map.md` (Menus / Boxes / Not switched / Seed).

## Review Focus

1. A branch manager with no placement but a managed branch: must reach only the managed branch (not all branches), and the screen must not show the all-branch picker. Pinned in Task 3 (`managerWithManagedBranchIsNotCompanyWide`) and Task 5 (picker follows `allBranches`).
2. A Finance User who *has* a branch loses the all-branch reach the stopgap `5bd8467` gave by role. Intended (decision 4); the switch report must list such users so the owner can move them. Pinned in Task 2 (report row) and Task 3 (`financeUserWithBranchSeesOnlyOwn`).
3. Approving a top-up as a non-admin with only `topup-requests:UPDATE`: the inner `WalletService.credit` call must pass. Pinned in Task 4 (`approveCreditsWithTopupUpdateOnly`).
4. Dashboard wallet card and booking balance for a user with no Finance ticks must keep working (service `getForBranch` / `summarise` untouched). Pinned in Task 4 (`serviceReadsStayOpenForSystemCallers`).
5. A user with no branch and no ticks calling `company-summary` directly: refused, not an empty list. Pinned in Task 3 (`companySummaryNeedsAllBranchReach`).

---

### Task 1: Tick map and baseline of today's Finance access

**Files:**
- Create: `docs/superpowers/plans/finance-tick-map.md`
- Create: `backend/src/test/resources/finance-baseline.json`
- Create: `backend/src/test/java/com/courier/modules/finance/FinanceAccessBaselineTest.java`

**Interfaces:**
- Produces: `finance-baseline.json` — per built-in role (same role list and `"(custom role, no permissions)"` row as `shipment-baseline.json`) the booleans `viewWallet, viewTransactions, recharge, requestTopup, approveTopup, creditDebit, viewRechargeReport, viewFinanceReport`. Task 2's proof test reads it.

- [ ] **Step 1:** Write `finance-tick-map.md` from the Tick map above plus the seed rules of Task 2.
- [ ] **Step 2:** Write `FinanceAccessBaselineTest.baselineMatchesTodaysRules`, modelled on `ShipmentAccessBaselineTest`: compute each role's booleans from today's rules and assert they equal the JSON. Today's rules: view wallet / transactions / top-ups = sidebar rule `WALLET_READ` or role in `ACCOUNTS_DESK`; recharge = `WALLET_RECHARGE` or role in `WALLET_RECHARGERS` (`COMPANY_ADMIN, BRANCH_MANAGER, FINANCE_USER`); request top-up = the dashboard's `REQUESTERS`; approve / credit / debit = `COMPANY_ADMIN` only; recharge report = `WALLET_READ` or role in `FINANCE + BRANCH_MANAGER`; finance report = `FINANCE_REPORT_READERS` (`COMPANY_ADMIN, FINANCE_USER, ACCOUNTS`). Read the exact role sets from `navigation.config.ts`, `app.routes.ts`, `wallet-dashboard.ts` and the role/permission seeds; write the JSON from them.
- [ ] **Step 3:** Run `cd backend && mvn -q test -Dtest=FinanceAccessBaselineTest`. Expected: PASS (it records today; it is a fixture check, not RED/GREEN).
- [ ] **Step 4:** Commit `feat(permissions): finance tick map and access baseline`.

### Task 2: Seed Finance ticks (nobody changes)

**Files:**
- Create: `backend/src/main/resources/db/migration/V193__finance_tick_seed.sql` (number per Global Constraints)
- Modify: `backend/src/test/java/com/courier/modules/finance/FinanceAccessBaselineTest.java`

**Interfaces:**
- Consumes: `finance-baseline.json` (Task 1).
- Produces: `role_menu` / `user_menu_grants` rows for the five menus; `tick_switch_report` rows for this module.

- [ ] **Step 1: Failing test** `FinanceAccessBaselineTest.seededTicksGiveEveryRoleTheBaseline`: run the migration on the test DB (same harness as the shipment proof), compute each role's effective ticks, map them through the Tick map, assert equal to `finance-baseline.json`. Also `financeUserWithBranchIsReported`: a seeded Finance User with a branch appears in `tick_switch_report` with menu `branch-wallet`, reason containing `all branches`.
- [ ] **Step 2:** Run it. Expected: FAIL (no seed yet).
- [ ] **Step 3:** Write the migration, following `V178__shipment_tick_seed.sql`:
  - role READ on each Finance menu: kept as assigned; a role with no assigned menus gets its built-in rule from the baseline;
  - role CREATE on `branch-wallet`: where the role can recharge today; CREATE on `topup-requests`: where it can request a top-up;
  - role UPDATE on `branch-wallet` / `topup-requests`: nobody (only admins today, and admins pass anyway); UPDATE on `wallet-recharge-report`: wherever READ is ticked (re-check is open to its viewers today);
  - role DOWNLOAD: wherever READ is ticked;
  - user rows: only where the user really differs from their roles (granted / revoked `WALLET_*` permission); an unticked READ stays unticked;
  - report rows: boxes that said something the system did not do, plus every non-admin `FINANCE_USER` who has a branch (reason: `loses all branches: has own branch`).
- [ ] **Step 4:** Run the test. Expected: PASS.
- [ ] **Step 5:** Commit `feat(permissions): finance tick seed`.

### Task 3: Branch reach — no own branch means all branches

**Files:**
- Modify: `backend/src/main/java/com/courier/modules/finance/application/WalletServiceImpl.java` (`resolveBranchForRead`, `resolveBranchForWrite`, `searchRechargeAttempts`, `companySummary`, remove `isFinanceUser`)
- Modify: `backend/src/main/java/com/courier/modules/finance/application/WalletTopupRequestServiceImpl.java` (its branch resolution and `search` scoping)
- Modify: `backend/src/main/java/com/courier/modules/company/api/MyTicksController.java` (+ its response DTO)
- Test: `WalletServiceImplTest`, `WalletTopupRequestServiceImplTest`, `MyTicksControllerTest`

**Interfaces:**
- Produces: in each wallet service `private boolean reachesAllBranches(AuthenticatedUser caller, UUID companyId)` = admin, or `ownBranch(caller, companyId).isEmpty()`. `GET /api/v1/me/ticks` gains `"allBranches": boolean` computed the same way (placement, else managed branch, via the finance `BranchDirectoryPort` or an equivalent company-module lookup).

- [ ] **Step 1: Failing tests** in `WalletServiceImplTest`:
  - `unplacedUserReadsAnyBranch`: role `OPS_MNGR`, no branch, `getForBranch(BRANCH)` returns the wallet;
  - `unplacedUserMustNameBranch`: same user, `getForBranch(null)` throws `BusinessRuleException` containing `Name a branch`;
  - `unplacedUserTransactsOnAnyBranch`: `openRecharge(BRANCH…)` reaches the gateway for `BRANCH`;
  - `financeUserWithBranchSeesOnlyOwn`: `FINANCE_USER` placed at `BRANCH`, `getForBranch(OTHER_BRANCH)` throws `ResourceNotFoundException`;
  - `managerWithManagedBranchIsNotCompanyWide`: `BRANCH_MANAGER`, no placement, manages `BRANCH`; `getForBranch(OTHER_BRANCH)` throws `ResourceNotFoundException`;
  - `companySummaryNeedsAllBranchReach`: operator placed at `BRANCH`, `companySummary()` throws `ForbiddenException`.
  - Replace the `financeUser*` tests from `5bd8467` with the above (a Finance User is no longer special).
  - In `WalletTopupRequestServiceImplTest`: `unplacedUserSearchesAllBranches` (criteria branch null ⇒ no branch filter) and `placedUserSearchesOwnOnly`.
  - In `MyTicksControllerTest`: `allBranchesTrueWithoutBranch`, `allBranchesFalseForPlacedUser`.
- [ ] **Step 2:** Run `mvn -q test -Dtest='WalletServiceImplTest,WalletTopupRequestServiceImplTest,MyTicksControllerTest'`. Expected: the new tests FAIL (unplaced user gets `You are not assigned to a branch`; no `allBranches` field).
- [ ] **Step 3:** Implement `reachesAllBranches` in both services and use it wherever `isAdmin(caller)` / `companyWide` decides branch reach; `companySummary` throws `ForbiddenException("Only staff without a branch of their own can see every branch.")` when it is false; add `allBranches` to `/me/ticks`.
- [ ] **Step 4:** Run the same command. Expected: PASS.
- [ ] **Step 5:** Commit `feat(permissions): staff without a branch reach every branch's wallet`.

### Task 4: Server decides Finance by ticks

**Files:**
- Modify: `backend/src/main/java/com/courier/modules/company/application/SwitchedMenus.java` (add the five codes under `// Finance`)
- Modify: `BranchWalletController.java` (READ checks on `get`, `summary`, `transactions`, `companySummary`)
- Modify: `WalletServiceImpl.java`, `WalletTopupRequestServiceImpl.java` (checks per Tick map; drop `COMPANY_ADMIN_ONLY`, `FINANCE_READERS`, `BRANCH_WRITERS`, `COMPANY_USERS_ONLY` where replaced)
- Modify: `backend/src/test/java/com/courier/shared/security/TickCoverageTest.java` (`SWITCHED_CLASSES` += `WalletTopupRequestServiceImpl`, `BranchWalletController`, `TopupRequestController`)
- Create: `backend/src/test/java/com/courier/modules/finance/FinanceTickAccessTest.java`
- Modify: `UserPermissionServiceImpl` only if the module-permission sync must skip the new switched codes (it did for shipments in `6a4262c`; mirror that).

**Interfaces:**
- Consumes: Tick map; `Ticks.can` / `Ticks.canAny`.
- Produces: `/me/ticks` `switchedMenus` includes the five codes (screens rely on it in Task 5).

- [ ] **Step 1: Failing test** `FinanceTickAccessTest`, built like `ShipmentTickAccessTest` (evaluate the real `@PreAuthorize` text with a stubbed `@ticks`), one test per Tick-map row, e.g.:
  - `creditNeedsBranchWalletUpdate`: `holds("branch-wallet", UPDATE)` ⇒ `allowed("credit")` true; `holds("branch-wallet", READ)` ⇒ false;
  - `approveCreditsWithTopupUpdateOnly`: `holds("topup-requests", UPDATE)` ⇒ `allowed("approve")` and `allowed("credit")` both true;
  - `rechargeNeedsCreateAndIsNeverPlatform`: `holds("branch-wallet", CREATE)` as `OPERATOR` ⇒ `openRecharge` true; signed in as `SUPER_ADMIN` ⇒ false;
  - `readsAcceptAnyFinanceMenu`: `holds("finance-reports", READ)` ⇒ controller `summary` true, `transactions` false;
  - `serviceReadsStayOpenForSystemCallers`: `WalletServiceImpl.getForBranch` and `summarise` keep `isAuthenticated()`.
- [ ] **Step 2:** Run `mvn -q test -Dtest='FinanceTickAccessTest,TickCoverageTest'`. Expected: FAIL (old role expressions; coverage names the unchecked methods once classes are listed).
- [ ] **Step 3:** Apply the Tick map; add the codes to `SwitchedMenus`; mark any remaining public method of a listed class with its check or `@PublicEndpoint("reason")`.
- [ ] **Step 4:** Run the same command, then the full backend suite (`mvn -q test`; `grep -lE 'failures="[1-9]|errors="[1-9]' target/surefire-reports/*.xml` prints nothing). Expected: PASS.
- [ ] **Step 5:** Commit `feat(permissions): finance decided by ticks on the server`.

### Task 5: Finance screens follow ticks

**Files:**
- Modify: `frontend/src/app/app.routes.ts` (the five Finance routes and `reports/finance`: `tickGuard` with `tick: { menu, action: 'READ' }`; recharge route `tick: { menu: 'branch-wallet', action: 'CREATE' }`; keep `roles` as the legacy fallback like the shipment routes)
- Modify: `frontend/src/app/core/navigation/navigation.config.ts` (add `tick: { menu: <id>, action: 'READ' }` on the four Finance leaves and `finance-reports`)
- Modify: `frontend/src/app/core/auth/ticks.service.ts` (+ spec): read `allBranches`, expose `allBranches(): boolean`
- Modify: `features/branch-wallet/wallet-dashboard.ts`, `wallet-transactions.ts`, `wallet-recharge.ts`, `topup-requests.ts`, `wallet-recharge-report.ts`, `features/reports/finance-report.ts`
- Delete: `features/branch-wallet/wallet-scope.util.ts` and its spec (replaced by `ticks.allBranches()`)
- Test: `ticks.service.spec.ts`, new `features/branch-wallet/finance-ticks.spec.ts`, `core/auth/tick-coverage.spec.ts` (add the Finance routes)

**Interfaces:**
- Consumes: `/me/ticks` `allBranches`, `switchedMenus` (Tasks 3–4); `PermissionService.can(menu, action, legacy?)`.

- [ ] **Step 1: Failing tests** in `finance-ticks.spec.ts` (render each page with a stubbed `TicksService`):
  - picker shown when `allBranches()` true, hidden when false (whatever the roles);
  - Credit / Debit buttons follow `can('branch-wallet','UPDATE')`; Recharge follows `CREATE`; Request Top-up follows `can('branch-wallet','CREATE') || can('topup-requests','CREATE')`; Export follows `can('wallet-transactions','DOWNLOAD')`;
  - Top-up Requests approve/reject column follows `can('topup-requests','UPDATE')`;
  - no page redirects to `/unauthorized` from its own role check when the route's tick is held.
- [ ] **Step 2:** Run `cd frontend && npx ng test --watch=false --include src/app/features/branch-wallet/finance-ticks.spec.ts`. Expected: FAIL.
- [ ] **Step 3:** Replace each page's `hasAnyRole` / `canAccess` / `VIEWERS` `ngOnInit` redirect with `perms.can(...)` per the Tick map (legacy argument = today's rule, so behaviour is unchanged until `switchedMenus` lists the menu); picker uses `ticks.allBranches()`.
- [ ] **Step 4:** Run full `npx ng test --watch=false` and `npx ng build`. Expected: all pass, build OK.
- [ ] **Step 5:** Commit `feat(permissions): finance screens follow ticks`.

### Task 6: Prove it end to end and hand over

- [ ] **Step 1:** Start the local stack; with a scratch copy of the DB (see memory note "Local test company seed"), sign in as: a no-branch Ops Mng with Finance ticked (sees picker, any branch, no Credit unless UPDATE); a branch operator with Branch Wallet READ only (own branch, no Recharge); the same operator unticked (Finance gone, dashboard wallet card still shows). Never book or move real money on prod.
- [ ] **Step 2:** Open the switch report panel on User Permissions; confirm the Finance rows (Task 2) appear.
- [ ] **Step 3:** Changelog entry covering Tasks 1–5 and the deploy note: backend + frontend rebuild, Flyway V193 runs, back up with mysqldump first.

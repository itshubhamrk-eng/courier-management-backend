# Permission Ticks — Foundation + Shipments Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Make per-menu ticks (Create / Read / Update / Delete / Download) the thing that decides access, on server and screens, for the Shipments module; and build the shared machinery every later module reuses.

**Architecture:** A `TickService` computes a user's effective ticks (user box if set, else union of role ticks; admins all; company menu locks remove). A `@ticks` bean exposes `can / canAny` to `@PreAuthorize`. Ticks are served from a 60 s per-user cache, never from the JWT. The frontend reads `GET /api/v1/me/ticks` and gates menus and buttons with `PermissionService.can(menu, action)`. A module is "switched" when its menu codes are listed in `SwitchedMenus`; unswitched modules keep today's rules.

**Tech Stack:** Spring Boot (method security, JPA, Flyway, MySQL), Caffeine, JUnit 5 + Mockito, Angular 20 signals, Vitest (`npx ng test --watch=false`).

**Spec:** `docs/superpowers/specs/2026-12-12-permission-ticks-design.md`

**Scope:** This is plan 1 of 9. Later plans (Manifests & Hub Operations, Movement, Finance & Wallet, Customers/TBB/Billing, Vendor Management, Masters & Rates, Reports, Administration) each repeat Tasks 8–11 for their module and need no new machinery.

## Global Constraints

- Authority for admins: `COMPANY_ADMIN`, `SUPER_ADMIN`, platform admin always pass every tick; exception: a menu in `company_menu_locks` fails for everyone in that company except `SUPER_ADMIN` / platform admin.
- Actions: exactly `CREATE, READ, UPDATE, DELETE, DOWNLOAD`. Print = `READ`. Export / PDF / zip download = `DOWNLOAD`. Dispatch, receive / in-scan, deliver, approve / reject, assign, scan, activate / suspend, renew = `UPDATE`. Import = `CREATE`. Search / list = `READ`.
- Branch / data scope checks inside services are not touched.
- Hub and vendor sidebar narrowing (`HUB_HIDDEN`, `PARTNER_GROUPS`) is not touched.
- Switch-over must not change anyone's effective access; old user unticks that had no effect are not applied, and are reported.
- Tick changes must reach a signed-in user within ~60 s without re-login.
- Unswitched modules: Role and User Permissions screens keep syncing `role_permissions` / `user_permission_overrides` exactly as today.
- Flyway is forward-only; next free version is `V177`.
- Repo rules: update `MEMORY/CHANGELOG.md` per task (newest first, after the line `**Update this file at the end of every task.**`); commit with `git -c user.name="Softech" -c user.email="softech@Mac.lan" commit`; stage only this plan's files (other sessions share the checkout); never create real bookings or manifests while testing.
- Backend tests: `cd backend && mvn -q test`. Frontend: `cd frontend && npx ng test --watch=false` and `npx tsc -p tsconfig.app.json --noEmit`.

## Review Focus

1. **User with two roles, one ticked and one not** → union: allowed. (Task 2 test.)
2. **User box explicitly FALSE while role is TRUE, then role later changes** → stays denied; a NULL box follows the new role value. (Task 2 test.)
3. **Admin edits a user's ticks while that user is signed in** → the user's next request after ≤60 s (same instance: immediately) follows the new ticks. (Task 3 test.)
4. **Branch manager grants a tick they do not hold, or edits their own ticks** → save refused with a message naming the box; nothing saved. (Task 6 test.)
5. **A locked menu for a company** → `COMPANY_ADMIN` is denied on the server and `/me/ticks` omits it. (Task 2 test.)

---

## File Structure

Backend, all under `backend/src/main/java/com/courier/`:

| File | Responsibility |
|---|---|
| `modules/company/domain/TickAction.java` (new) | The five actions. |
| `modules/company/domain/RoleMenu.java`, `UserMenuGrant.java` (modify) | Add download; user grant becomes tri-state. |
| `modules/company/application/TickService.java` + `TickServiceImpl.java` (new) | Effective ticks for a user; cache; evict. |
| `modules/company/application/SwitchedMenus.java` (new) | The set of menu codes whose module is switched. |
| `shared/security/Ticks.java` (new, bean name `ticks`) | `can / canAny` for `@PreAuthorize`. |
| `shared/security/TickLookupPort.java` (new) | What `Ticks` needs from company module (implemented by `TickServiceImpl`). |
| `modules/company/api/MyTicksController.java` (new) | `GET /api/v1/me/ticks`. |
| `modules/company/application/UserPermissionServiceImpl.java`, `RoleMenuServiceImpl.java` (modify) | Save download; tri-state; escalation rules; evict cache. |
| `resources/db/migration/V177__tick_columns.sql`, `V178__shipment_tick_seed.sql` (new) | Schema; Shipments baseline seed. |

Frontend, under `frontend/src/app/`:

| File | Responsibility |
|---|---|
| `core/auth/ticks.service.ts` (new) | Fetch + poll `/me/ticks`; `can(menu, action)`. |
| `core/auth/permission.service.ts` (modify) | Expose `can(menu, action)`. |
| `core/navigation/navigation.service.ts` (modify) | Switched leaf visible iff `READ`. |
| `features/user-permissions/*`, `features/roles/*` (modify) | Download column; locked admin boxes; tri-state save. |
| Shipment screens (modify) | Buttons gated by `can`. |

---

### Task 1: Schema and entities — download tick, tri-state user boxes, leaf flag

**Files:**
- Create: `backend/src/main/resources/db/migration/V177__tick_columns.sql`
- Create: `backend/src/main/java/com/courier/modules/company/domain/TickAction.java`
- Modify: `modules/company/domain/RoleMenu.java`, `UserMenuGrant.java`, `MenuItem.java`
- Test: `backend/src/test/java/com/courier/modules/company/domain/UserMenuGrantTest.java`

**Interfaces:**
- Produces:
  - `enum TickAction { CREATE, READ, UPDATE, DELETE, DOWNLOAD }`
  - `RoleMenu.allows(TickAction): boolean`, `RoleMenu.isCanDownload()`
  - `UserMenuGrant.choice(TickAction): Boolean` — `null` = follow role
  - `MenuItem.isLeaf(): boolean` (column `is_leaf`); `isGroup()` becomes `!isLeaf()`

- [ ] **Step 1: Write the failing test**

```java
@Test void nullBoxFollowsRole() {
    UserMenuGrant g = new UserMenuGrant();
    g.setCanRead(null); g.setCanCreate(Boolean.FALSE); g.setCanDownload(Boolean.TRUE);
    assertThat(g.choice(TickAction.READ)).isNull();
    assertThat(g.choice(TickAction.CREATE)).isFalse();
    assertThat(g.choice(TickAction.DOWNLOAD)).isTrue();
}
```

- [ ] **Step 2: Run** `mvn -q test -Dtest=UserMenuGrantTest` — FAIL (no `choice`, no `TickAction`).

- [ ] **Step 3: Write `V177__tick_columns.sql`**
  - `role_menu`: add `can_download BOOLEAN NOT NULL DEFAULT FALSE`.
  - `user_menu_grants`: add `can_download BOOLEAN NULL`; alter `can_create / can_read / can_update / can_delete` to `BOOLEAN NULL`.
  - `menu_items`: add `is_leaf BOOLEAN NOT NULL DEFAULT FALSE`; `UPDATE menu_items SET is_leaf = TRUE WHERE permission_module IS NOT NULL OR route IS NOT NULL`.
  - Insert `menu_items` rows for every leaf id in `frontend/src/app/core/navigation/navigation.config.ts` that has no row (compare by `code`; MSRTC leaves are known missing), `is_leaf = TRUE`, parent by the config's nesting.
  - Do **not** null-out existing user values here; that happens per module (Task 8).

- [ ] **Step 4: Update entities** — `UserMenuGrant` fields become `Boolean` (nullable) plus `canDownload`; replace `allows(PermissionAction)` callers with `choice(TickAction)` where the result may be null (existing callers that need a boolean treat `null` as "follow role" via `RoleMenu`). `RoleMenu` gains `canDownload` and `allows(TickAction)`. `MenuItem` gains `leaf`.

- [ ] **Step 5: Run** `mvn -q test -Dtest='UserMenuGrantTest,UserPermissionServiceImplTest,RoleMenuServiceImplTest'` — PASS.

- [ ] **Step 6: Changelog + commit** — `feat(permissions): download tick, tri-state user boxes, menu leaf flag`.

---

### Task 2: `TickService` — effective ticks

**Files:**
- Create: `modules/company/application/TickService.java`, `TickServiceImpl.java`, `SwitchedMenus.java`
- Create: `shared/security/TickLookupPort.java`
- Test: `backend/src/test/java/com/courier/modules/company/application/TickServiceImplTest.java`

**Interfaces:**
- Consumes: Task 1 entities; `RoleMenuRepository`, `UserMenuGrantRepository`, `CompanyMenuLockRepository`, `MenuItemRepository`, the user's role ids (same source `UserPermissionServiceImpl.allowedMenuCodes` uses).
- Produces:
  - `record EffectiveTicks(boolean admin, Map<String, Set<TickAction>> byMenu, Set<String> lockedMenus)` with `boolean can(String menuCode, TickAction a)`
  - `TickLookupPort { EffectiveTicks ticksOf(UUID userId, UUID companyId, Set<String> roles); void evictUser(UUID userId); void evictCompany(UUID companyId); }` — `TickService extends TickLookupPort`
  - `SwitchedMenus.contains(String menuCode): boolean`, `SwitchedMenus.all(): Set<String>` — starts **empty**.

Rules `EffectiveTicks.can` must implement, in this order:
1. roles contain `SUPER_ADMIN` or platform admin → true.
2. `menuCode` in `lockedMenus` → false.
3. `admin` (`COMPANY_ADMIN`) → true.
4. else `byMenu.get(menuCode)` contains the action, where each box = user `choice` if non-null, else OR over the user's roles' `role_menu` rows.

- [ ] **Step 1: Write failing tests** (Mockito, repositories mocked):

```java
@Test void unionOfTwoRoles()            // role A read=false, role B read=true, no user row -> can READ
@Test void explicitFalseBeatsRole()     // role read=true, user choice READ=FALSE -> denied
@Test void nullBoxFollowsRoleChange()   // user choice null; role flips true->false after evict -> denied
@Test void companyAdminHasEverything()  // no rows at all -> can("booking", DELETE)
@Test void lockedMenuDeniesCompanyAdmin() // lock on "booking" -> COMPANY_ADMIN denied, SUPER_ADMIN allowed
@Test void unknownMenuDeniedForNonAdmin()
```

- [ ] **Step 2: Run** `mvn -q test -Dtest=TickServiceImplTest` — FAIL.
- [ ] **Step 3: Implement** `TickServiceImpl.ticksOf` (no cache yet) per the rules above; two queries (role rows for the user's roles, user rows) plus locks.
- [ ] **Step 4: Run** — PASS.
- [ ] **Step 5: Changelog + commit** — `feat(permissions): effective tick computation`.

---

### Task 3: Cache and the `@ticks` bean

**Files:**
- Modify: `backend/pom.xml` (add `com.github.ben-manes.caffeine:caffeine` if absent), `TickServiceImpl.java`
- Create: `shared/security/Ticks.java`
- Test: `backend/src/test/java/com/courier/shared/security/TicksTest.java`, extend `TickServiceImplTest`

**Interfaces:**
- Consumes: `TickLookupPort`, `SecurityUtils.requireCurrentUser()` (`userId()`, company id, `roles()`).
- Produces (bean name `ticks`):
  - `boolean can(String menuCode, String action)`
  - `boolean canAny(String... menuColonAction)` — each arg `"menu:ACTION"`, e.g. `canAny("booking:CREATE", "consignment-booking:CREATE")`
  - Unknown action string → `IllegalArgumentException` (fails loudly in tests, not silently open).

Cache: Caffeine, key `userId`, `expireAfterWrite(60 s)`, max 10 000. `evictUser` invalidates one key; `evictCompany` invalidates all (simple and rare).

- [ ] **Step 1: Failing tests**

```java
@Test void secondCallWithin60sHitsCache()   // repositories called once for two ticksOf calls
@Test void evictUserReloads()               // after evictUser, repositories called again and new value seen
@Test void canAnyTrueWhenOneMatches()
@Test void badActionThrows()                // ticks.can("booking","APPROVE") -> IllegalArgumentException
```

- [ ] **Step 2: Run** — FAIL. **Step 3: Implement.** **Step 4: Run** — PASS.
- [ ] **Step 5: Changelog + commit** — `feat(permissions): tick cache and @ticks security bean`.

---

### Task 4: `GET /api/v1/me/ticks`

**Files:**
- Create: `modules/company/api/MyTicksController.java`
- Test: `backend/src/test/java/com/courier/modules/company/api/MyTicksControllerTest.java`

**Interfaces:**
- Produces: response body
  `{ "admin": boolean, "switchedMenus": string[], "ticks": { "<menuCode>": ["READ","CREATE",...] } }`
  — `ticks` lists only switched, unlocked menus with at least one action; for an admin `ticks` holds every switched unlocked menu with all five actions. `@PreAuthorize("isAuthenticated()")`.

- [ ] **Step 1: Failing test** — non-admin with READ on `booking` (switched via a test `SwitchedMenus`) gets `{"admin":false,"switchedMenus":["booking"],"ticks":{"booking":["READ"]}}`; locked menu absent for `COMPANY_ADMIN`.
- [ ] **Step 2–4:** run FAIL, implement, run PASS.
- [ ] **Step 5: Changelog + commit** — `feat(permissions): /me/ticks endpoint`.

---

### Task 5: Saving ticks — download, tri-state, cache eviction

**Files:**
- Modify: `modules/company/application/UserPermissionServiceImpl.java`, `RoleMenuServiceImpl.java`, their request/response DTOs under `modules/company/api/`
- Test: existing `UserPermissionServiceImplTest`, `RoleMenuServiceImplTest`

**Interfaces:**
- Consumes: `TickLookupPort.evictUser / evictCompany`.
- Produces: per-menu DTO rows gain `canDownload`; user rows also return `roleDefault` per action (`roleCreate, roleRead, roleUpdate, roleDelete, roleDownload`) so the screen can tell "follows role" from "explicit".

Behaviour:
- User save: for each box, store `NULL` when the submitted value equals the role default, else the submitted value. A row whose five boxes are all `NULL` is deleted.
- Role save: stores `can_download`; calls `evictCompany`. User save calls `evictUser`.
- For menus **not** in `SwitchedMenus`: keep today's `syncModulePermissions` / override sync unchanged. For switched menus: skip that sync.

- [ ] **Step 1: Failing tests**

```java
@Test void boxEqualToRoleDefaultStoredAsNull()
@Test void allNullRowIsDeleted()
@Test void downloadTickSavedForRoleAndUser()
@Test void userSaveEvictsThatUser()
@Test void unswitchedMenuStillSyncsModulePermissions()
@Test void switchedMenuSkipsModuleSync()
```

- [ ] **Step 2–4:** run FAIL, implement, run PASS.
- [ ] **Step 5: Changelog + commit** — `feat(permissions): save download tick, tri-state user boxes`.

---

### Task 6: Who may change ticks

**Files:**
- Modify: `UserPermissionServiceImpl.java` (save path)
- Test: `UserPermissionServiceImplTest`

**Interfaces:**
- Consumes: `TickLookupPort.ticksOf` for the caller.
- Produces: `BusinessRuleException` messages (exact text):
  - `"You cannot change your own permissions."`
  - `"You cannot give %s on %s because you do not have it yourself."` (action label, menu title)

Rules: caller `COMPANY_ADMIN` / `SUPER_ADMIN` → no limit except self-edit is refused for non-admins only (admins' ticks are ignored anyway). Non-admin caller (branch manager, already limited to own-branch users by `requireManageableByCaller`): refuse self-edit; refuse any box being set to `TRUE` that the caller's effective ticks lack. Setting `FALSE` or `NULL` is always allowed. The whole save is refused; nothing is partially stored.

- [ ] **Step 1: Failing tests**

```java
@Test void branchManagerCannotEditOwnTicks()
@Test void branchManagerCannotGrantTickTheyLack()   // message names the box
@Test void branchManagerCanGrantTickTheyHold()
@Test void branchManagerCanUntickAnything()
@Test void refusedSaveStoresNothing()
```

- [ ] **Step 2–4:** run FAIL, implement, run PASS.
- [ ] **Step 5: Changelog + commit** — `feat(permissions): no self-edit, no granting ticks you lack`.

---

### Task 7: Frontend foundation — ticks service, `can()`, Download column

**Files:**
- Create: `frontend/src/app/core/auth/ticks.service.ts`, `ticks.service.spec.ts`
- Modify: `core/auth/permission.service.ts`, `core/navigation/navigation.service.ts` (+ spec), `features/user-permissions/*`, `features/roles/*` (the role-menu editor)

**Interfaces:**
- Consumes: `GET /api/v1/me/ticks` (Task 4 shape).
- Produces:
  - `TicksService`: `readonly loaded: Signal<boolean>`, `isSwitched(menu: string): boolean`, `can(menu: string, action: TickAction): boolean`, `refresh(): void`
  - `type TickAction = 'CREATE' | 'READ' | 'UPDATE' | 'DELETE' | 'DOWNLOAD'`
  - `PermissionService.can(menu, action)` delegates to `TicksService`; returns `true` for a menu that is **not** switched (old rules still gate it elsewhere).

Behaviour:
- Fetch when `auth.user()` becomes set; refetch every 60 s while signed in; `refresh()` after the admin screens save.
- `NavigationService.canSee`: if `ticks.isSwitched(node.id)` → visible iff `can(node.id, 'READ')`; else existing logic. `HUB_HIDDEN` / partner narrowing stay as outer filters.
- User Permissions and Role screens: add a **Download** column. Admin role / admin user: all boxes ticked and disabled, Save hidden. User screen shows a box that follows the role in a lighter style (uses `role*` defaults from Task 5) and sends the plain boolean; the server does the NULL folding.
- A refused save (Task 6) shows the server message as the error toast.

- [ ] **Step 1: Failing specs**

```ts
it('can() is true for an unswitched menu');
it('can() follows /me/ticks for a switched menu');           // {booking:['READ']} -> READ true, CREATE false
it('admin can everything on switched menus');
it('navigation hides a switched leaf without READ and shows it with READ');
it('refetches after refresh()');
```

- [ ] **Step 2: Run** `npx ng test --watch=false` — FAIL. **Step 3: Implement.** **Step 4:** tests PASS, `npx tsc -p tsconfig.app.json --noEmit` clean.
- [ ] **Step 5: Browser check** on `localhost:4200` as Demo Admin: User Permissions and Roles show a Download column; admin role boxes locked.
- [ ] **Step 6: Changelog + commit** — `feat(permissions): ticks service, Download column, locked admin boxes`.

---

### Task 8: Shipments baseline and seed (nobody's access changes)

Shipments module menu codes: `booking`, `quick-booking`, `consignment-booking`, `business-booking`, `shipment-search`, `track`.

**Files:**
- Create: `backend/src/test/java/com/courier/modules/shipment/ShipmentAccessBaselineTest.java`
- Create: `backend/src/main/resources/db/migration/V178__shipment_tick_seed.sql`
- Create: `docs/superpowers/plans/shipment-tick-map.md` (the action table below, kept as the module's reference)

**Interfaces:**
- Produces: the **tick map** for this module (used by Tasks 9–10):

| Service method group (`ShipmentServiceImpl` / controllers) | Today's check | New check |
|---|---|---|
| create, preview/quote (`hasAuthority('SHIPMENT_CREATE')`, lines ~285, ~527) | SHIPMENT_CREATE | `canAny("booking:CREATE","quick-booking:CREATE","consignment-booking:CREATE","business-booking:CREATE")` |
| update, charge edit, consignee/address edit (`WRITERS or SHIPMENT_UPDATE`, ~557, ~1544, ~2612–2718 non-movement) | role or SHIPMENT_UPDATE | `canAny("shipment-search:UPDATE","consignment-booking:UPDATE","booking:UPDATE")` |
| payment-mode change, admin-only edits (`hasRole(COMPANY_ADMIN)`, ~718–910, ~1135) | COMPANY_ADMIN | `can("shipment-search","UPDATE")` |
| cancel / delete (`WRITERS or SHIPMENT_DELETE`, ~1501) | role or SHIPMENT_DELETE | `can("shipment-search","DELETE")` |
| get, list, search, history, prints (`READERS`, ~1009–1490, ~2393, ~2772–2837) | authenticated | `canAny("shipment-search:READ","booking:READ","quick-booking:READ","consignment-booking:READ","business-booking:READ","track:READ")` |
| shipment list export / Excel / PDF download endpoints | authenticated | `can("shipment-search","DOWNLOAD")` |

  Movement methods in the same file (manifest attach/detach ~1587–1768, in-scan ~1857/2691, DRS/delivery ~2014–2319, override ~2417) are **out of scope** here and keep their current annotations; they move in the Manifests and Movement plans. Read methods used by movement screens too must also list those screens' READ once those modules switch — until then `canAny` above plus "menu not switched → old rule" (Task 9 helper) keeps them open.

- [ ] **Step 1: Baseline test.** For each built-in role (`COMPANY_ADMIN`, `BRANCH_MANAGER`, `OPERATOR`, `HUB_MANAGER`, `DELIVERY_OPERATOR`, accounts/finance roles in `Roles.java`, a role with no permissions), evaluate each row's **today** expression with that role's default authorities (from `DefaultPermissionCatalog`) and write the allowed/denied matrix to `target/shipment-baseline.json`. The test asserts the matrix equals a checked-in `src/test/resources/shipment-baseline.json` (generate once, review, commit).
- [ ] **Step 2: Write `V178__shipment_tick_seed.sql`.** For every company role × the six menus, set `role_menu` ticks so the new expressions give the same matrix: derive from the role's current `role_permissions` (`SHIPMENT_CREATE/READ/UPDATE/DELETE`) OR-ed with what its role tier passes today (`BRANCH_MANAGER`/`OPERATOR` pass `WRITERS`; everyone authenticated passes read and export). `can_download` = today's export access (all authenticated → TRUE wherever the role has the menu at all). Insert missing `role_menu` rows; update existing ones by OR (never remove a tick).
- [ ] **Step 3: Same migration, user rows.** For `user_menu_grants` on these six menus: set each box to `NULL` where it equals the (new) role value **or** where it is `FALSE` but today's server allows the action for that user (the ineffective untick). Before nulling, copy those ineffective unticks into a new table `tick_switch_report(company_id, user_id, menu_code, action, module, created_at)`.
- [ ] **Step 4: Migration test** (Flyway against the local MySQL `127.0.0.1:3307`, db `courier_db`): start backend, confirm V177/V178 applied, `SELECT COUNT(*) FROM tick_switch_report` runs.
- [ ] **Step 5: Changelog + commit** — `feat(permissions): shipments tick baseline and seed`.

---

### Task 9: Switch Shipments server checks

**Files:**
- Modify: `modules/shipment/application/ShipmentServiceImpl.java` (non-movement methods), `modules/shipment/api/ShipmentController.java` and any shipment export/print controller methods, `modules/company/application/SwitchedMenus.java`
- Test: `ShipmentAccessBaselineTest` (extend), `backend/src/test/java/com/courier/modules/shipment/ShipmentTickAccessTest.java`

**Interfaces:**
- Consumes: `@ticks.can / canAny` (Task 3), tick map (Task 8).
- Produces: `SwitchedMenus` contains the six shipment menu codes.

- [ ] **Step 1: Failing tests** in `ShipmentTickAccessTest` (method-security slice with a stub `TickLookupPort`):

```java
@Test void operatorWithoutCreateTickCannotBook()        // AccessDeniedException
@Test void customRoleWithCreateTickCanBook()            // no role tier, tick only
@Test void readTickNeededToListShipments()
@Test void downloadTickNeededToExport_readAloneDenied()
@Test void printAllowedWithReadOnly()
@Test void companyAdminAllowedWithNoRows()
@Test void movementMethodsUnchanged()                   // in-scan still passes for HUB_MANAGER by old rule
```

  And in `ShipmentAccessBaselineTest`: with seeded ticks, the new expressions produce the same matrix as the checked-in baseline.

- [ ] **Step 2: Run** — FAIL.
- [ ] **Step 3: Replace annotations** per the tick map. Remove `READERS`/`WRITERS` use from switched methods only; keep the constants for the movement methods.
- [ ] **Step 4: Add the six codes to `SwitchedMenus`.**
- [ ] **Step 5: Run** `mvn -q test` (full) — PASS.
- [ ] **Step 6: Changelog + commit** — `feat(permissions): shipments decided by ticks on the server`.

---

### Task 10: Switch Shipments screens

**Files:**
- Modify: `frontend/src/app/app.routes.ts` (the six routes), `features/shipment/shipment-create.ts`, `quick-booking.ts`, `consignment-booking.ts`, `shipment-list*.ts`, `shipment-view.ts`, `features/business-customer/*booking*.ts`, track page; a small `tickGuard` in `core/auth/`
- Test: `core/auth/tick.guard.spec.ts`, affected component specs

**Interfaces:**
- Consumes: `PermissionService.can(menu, action)` (Task 7).
- Produces: `tickGuard` — route `data: { tick: { menu: 'booking', action: 'READ' } }`; redirects to `/unauthorized` when `can` is false; waits for `TicksService.loaded`.

Button map: Save/Book → `CREATE` of that screen's menu; Edit, charge edit, payment-mode change → `shipment-search:UPDATE`; Cancel/Delete → `shipment-search:DELETE`; Export / Excel / PDF download → `shipment-search:DOWNLOAD`; Print buttons → shown with `READ` (no change).

- [ ] **Step 1: Failing specs** — guard blocks without READ / allows with READ / waits for load; shipment list hides Export without DOWNLOAD and shows Print with READ only; booking page hides Save without CREATE.
- [ ] **Step 2–4:** run FAIL, implement, tests + typecheck PASS.
- [ ] **Step 5: Browser check** (`localhost:4200`, backend `:8081`), read-only actions only — do not book: sign in as a branch user from the seed data; in another session as admin untick Download on Shipment Search for that user; within ~60 s Export disappears for the user and the export URL returns 403; Print still works; re-tick restores it.
- [ ] **Step 6: Changelog + commit** — `feat(permissions): shipment screens follow ticks`.

---

### Task 11: Guard test and switch-over report

**Files:**
- Create: `backend/src/test/java/com/courier/shared/security/TickCoverageTest.java`
- Create: `frontend/src/app/core/auth/tick-coverage.spec.ts`
- Create: `modules/company/api/TickSwitchReportController.java` (+ a simple list on the User Permissions screen)

**Interfaces:**
- Produces:
  - `TickCoverageTest`: (a) every `@PreAuthorize` SpEL that mentions `@ticks` parses and names only existing `menu_items` codes (read from the migration-seeded list in `src/test/resources/menu-codes.txt`, regenerated by a helper test) and valid actions; (b) every menu code in `SwitchedMenus` appears in at least one `READ` check; (c) in classes listed in a `SWITCHED_CLASSES` array (starts with the shipment controller), every public endpoint method is covered by a tick check or carries `@PublicEndpoint("reason")` (new marker annotation in `shared/security`).
  - `tick-coverage.spec.ts`: every route in `app.routes.ts` whose nav id is switched has `data.tick`.
  - `GET /api/v1/tick-switch-report` (`COMPANY_ADMIN` only) → rows `{ userName, branchName, menuTitle, action, module }` from `tick_switch_report`; shown as a dismissible panel "Old unticks that were not applied" on the User Permissions screen.

- [ ] **Step 1: Write the tests** — they must PASS for Shipments as switched; prove they bite by temporarily removing one annotation / one `data.tick` and seeing each FAIL with the method / route named, then restore.
- [ ] **Step 2: Implement the report endpoint and panel**; spec: panel lists rows and hides when empty.
- [ ] **Step 3: Full runs** — `mvn -q test`, `npx ng test --watch=false`, typecheck — all PASS.
- [ ] **Step 4: Changelog + commit** — `feat(permissions): tick coverage guard and switch-over report`.

---

## Recipe for the next module plans

Each later module repeats, with its own menu codes and tick map: Task 8 (baseline + seed + user-row cleanup into `tick_switch_report`), Task 9 (annotations + add codes to `SwitchedMenus` + add its classes to `SWITCHED_CLASSES`), Task 10 (routes + buttons). After the last module: a cleanup plan retires `role_permissions` / `user_permission_overrides` deciding access, the JWT `permissions` claim, and `PermissionService.canAccess`.

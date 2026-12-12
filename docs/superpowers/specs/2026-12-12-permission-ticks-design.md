# Permission ticks decide access — design

Date: 2026-12-12. Status: reviewed, awaiting owner approval.

## Intent and why

Admins assign Create / Read / Update / Delete (and now Download) ticks to roles and to
individual users on the Role and User Permissions screens. Today those ticks mostly do not
take effect: the server decides access by **role**, not by tick, and the screens use a
different rule again. The owner wants the ticks to be the truth: a person can do exactly
what is ticked for them, nothing more, and adding a new menu must make assigning access to
it easy.

### What is wrong today (found in the code)

1. **Server ignores ticks.** About 400 of ~630 `@PreAuthorize` checks are role-only
   (`hasRole('COMPANY_ADMIN')`, `isAuthenticated()`), usually through per-class constants
   `READ`, `WRITE`, `READERS`, `WRITERS`, `ADMIN`. Only ~220 check a permission authority.
   Ticking Create for a branch user often has no effect; unticking Read often removes nothing.
2. **Screens use a different rule.** `PermissionService.canAccess` returns
   `hasAnyPermission(perms)` when permissions are listed and ignores roles; otherwise roles.
   So the screen and server disagree: buttons show and then fail, or hide when allowed.
3. **No Download tick.** `PermissionAction.EXPORT` exists, but `role_menu` and
   `user_menu_grants` only have `can_create / can_read / can_update / can_delete`, and almost
   no export endpoint checks it.
4. **Ticks are per module, not per menu.** Several menus share one permission module
   (e.g. every Reports leaf maps to `REPORT`), so they cannot be ticked independently at the
   server even though `user_menu_grants` stores per-menu ticks.
5. **Changes wait.** Permissions are baked into the JWT at login; access token TTL is 15 min.

## Goals

- **Ticks decide.** Each action on the server requires a named tick on a named menu.
  The screens use the same ticks, so a visible button is never refused by the server.
- **Ticks per menu:** Create, Read, Update, Delete, Download.
- **Role = starting ticks; user ticks override** (role default flows through for any box
  the admin never changed for that user — same as today's override model).
- **Admins keep all.** `COMPANY_ADMIN` and `SUPER_ADMIN` (and platform admin) always pass
  every tick check; on the screens their boxes show ticked and locked.
- **New menu is easy:** one menu row + labels on its server actions and buttons; the tick
  boxes appear on the Role and User Permissions screens automatically.
- **Changes apply within about a minute**, without the user logging in again.

## Non-goals

- **Print does not change.** Printing (docket, label, POD, performa, manifest print) follows
  **Read** on that screen, exactly as now. It does not need the Download tick.
- **Branch / data scope does not change.** Which branch's rows a user sees stays governed by
  their own branch and the existing scope rules. Ticks say *what* they may do, not *where*.
- No new role types; no change to login, ban, revocation or tenant (company) isolation.

## Anti-goals (a failure even if it works)

- Anyone losing access they have today on the day of switch-over, unless an admin unticks it.
- A company owner locked out of their own company.
- A server action that ends up open to everyone, or closed to everyone, because a label was
  forgotten.
- Screen and server disagreeing again.

## Constraints

- Spring Boot backend, `@PreAuthorize` method security; Angular 20 frontend.
- Existing tables: `permissions`, `role_permissions`, `menu_items` (platform-level,
  `permission_module`), `role_menu`, `user_menu_grants`, `user_permission_overrides`.
- Forward-only Flyway migrations; live company data must migrate without loss.
- Must ship module by module; each step releasable and tested on its own.

## Approaches considered

- **A. Name the tick on every server action, module by module (chosen).** Replace the
  per-class role constants with tick checks; split a shared WRITE where one constant covers
  both create and update. Screens switch to the same tick names. Every rule sits next to the
  action it protects; reviewable; a guard test catches unlabelled actions.
  Trade-off: largest job (~600 checks).
- **B. One central URL-to-action table** (GET = Read, POST = Create, …). Little code, but the
  guess is often wrong (search and in-scan are POSTs but not Create) and it breaks silently
  as screens are added. Rejected.
- **C. Fix only the screens and add the Download box.** Quick, but the server still ignores
  ticks; anyone calling the API bypasses them. Fails "ticks decide". Rejected.

The owner chose **A, with ticks per menu**.

## Decided design

### 1. Tick vocabulary

- A tick is `menuCode` + action, action ∈ `CREATE, READ, UPDATE, DELETE, DOWNLOAD`.
- Authority string: `MENU:<menu-code>:<ACTION>`, e.g. `MENU:vendor-payouts:CREATE`.
  (Menu codes are the existing `menu_items.code` values, which mirror the frontend
  `navigation.config.ts` ids.)

### 2. Storage

- Add `can_download BOOLEAN NOT NULL DEFAULT FALSE` to `role_menu` and `user_menu_grants`.
- `role_menu` = a role's starting ticks per menu. `user_menu_grants` = what the admin set for
  one user per menu.
- **User ticks override box by box (tri-state).** The five `user_menu_grants` columns become
  nullable: `NULL` = follow the role, `TRUE`/`FALSE` = the admin's explicit choice for that
  user. Effective tick = the user's value if not null, else the union of their roles'
  `role_menu` ticks. The User Permissions screen saves only boxes that differ from the role
  default (a box put back to the role default is stored as `NULL`), so later role changes keep
  flowing through. Migration: any stored user value equal to the role's value becomes `NULL`.
- **During the rollout both systems stay editable.** A module not yet switched is still
  decided by `permissions` / `role_permissions` / `user_permission_overrides`, and saving the
  Role and User Permissions screens keeps syncing them for those modules exactly as today
  (`syncModulePermissions`). A switched module is decided only by ticks. The old tables are
  retired in a cleanup after the last module moves.
- **Leaf flag.** `menu_items` gets an explicit `is_leaf` (grantable) flag, so a menu no longer
  needs a `permission_module` to show tick boxes. Sidebar ids with no `menu_items` row yet
  (e.g. MSRTC) get rows.

### 3. Switch-over migration (nobody loses access)

For every company, role and menu, seed `role_menu` ticks so that the **effective access after
the switch equals the effective access before it**:
- Read / Create / Update / Delete: ticked where the role currently passes that menu's
  server checks (today mostly decided by role), or already had the tick.
- Download: ticked where the role currently can export on that menu.
- **Keep today's real access (owner decision).** Existing user rows are *not* honoured
  blindly: a user untick that has no effect today (server ignored it) must not start removing
  access on switch-over. For each switched module the migration rewrites user rows so each
  user's effective access equals what the server allows them today; boxes equal to the role
  default become `NULL`. `can_download` starts `NULL` (follows role).
- Each module's release produces a **report of users whose old unticks were not applied**
  (user, menu, action), so the owner can untick again deliberately.
The derivation per module is produced while switching that module (see §7), and checked by
the role-by-screen test before and after.

### 4. Server check

- One helper, used in annotations:
  `@PreAuthorize("@ticks.can('vendor-payouts', 'CREATE')")`
  (or a meta-annotation `@Tick(menu = "vendor-payouts", action = CREATE)`; builder's choice,
  as long as it is one line per action).
- `ticks.can(menu, action)`: true if the caller is `COMPANY_ADMIN`, `SUPER_ADMIN` or platform
  admin; otherwise true if the user's effective tick is set.
- An action used by several menus (e.g. shipment lookup used by booking and tracking) lists
  each: `@ticks.canAny(...)`.
- Print endpoints use the screen's `READ`.
- Export / download / bulk-zip endpoints use `DOWNLOAD`.
- Branch scope checks inside services stay as they are.
- **Actions beyond the five (owner decision): fold into UPDATE.** Dispatch, receive / in-scan,
  deliver / POD close, approve / reject, assign, scan, activate / suspend, renew all require
  `UPDATE` on their screen's menu. Import requires `CREATE`. Search / list requires `READ`.
  No extra tick boxes. (The fine-grained codes such as `MANIFEST_DISPATCH` stop deciding once
  their module switches.)
- **Company menu locks apply on the server.** A menu locked for a company
  (`company_menu_locks`) fails `ticks.can` for everyone in that company, including
  `COMPANY_ADMIN`; only `SUPER_ADMIN` / platform admin pass. `/me/ticks` omits locked menus and
  the tick screens show them as locked.

### 5. Fresh ticks (within about a minute)

- Ticks are **not** read from the JWT. `ticks.can` reads the user's effective ticks from a
  per-user cache (Caffeine, ~60 s expiry), evicted immediately when an admin saves that user's
  or that role's ticks on this server instance. Multi-instance: the 60 s expiry bounds the
  delay.
- The frontend fetches `GET /api/v1/me/ticks` on load and every ~60 s (and right after the
  admin saves their own changes), and drives menus and buttons from it.

### 6. Screens

- Role and User Permissions screens gain a **Download** column. Admin roles/users show all
  boxes ticked and locked.
- `PermissionService` gets `can(menu, action)` backed by `/me/ticks`; admins → always true.
- Navigation: a leaf shows when its menu has `READ`. Buttons use `can(menu, 'CREATE')` etc.
  The old roles-or-permissions rule (`canAccess`) is replaced on each screen as its module
  switches.

### 7. Rollout, module by module

Order (highest use first): Shipments / Consignment Booking → Manifests & Hub Operations →
Movement (in-scan, DRS, delivery, POD) → Finance & Wallet → Customers / TBB / Billing →
Vendor Management → Masters & Rates → Reports → Administration.

Per module:
1. Record today's access with the role-by-screen test (baseline).
2. Seed that module's `role_menu` ticks to match the baseline.
3. Replace its role checks with tick checks; split WRITE into CREATE/UPDATE/DELETE where needed.
4. Switch its screens to `can(menu, action)`.
5. Re-run the test: access must equal the baseline; then tick/untick cases must pass.
6. Ship.

### 8. Safety nets

- **Guard test (build fails):** every controller/service method reachable from an endpoint in
  a switched module carries a tick check (or is explicitly marked public / authenticated-only
  with a reason). Every `menu_items` leaf with a route has at least a READ check somewhere.
  Every frontend route in a switched module has a tick requirement.
- **Role-by-screen test:** for each built-in role, log in and hit each switched endpoint;
  compare allowed/denied with the expected tick table.
- **Lock-out guard:** saving ticks can never remove anything from admins (server ignores it).

### 8a. Who may change ticks (owner decision)

- Role ticks: `COMPANY_ADMIN` only (as today).
- User ticks: `COMPANY_ADMIN`, and a `BRANCH_MANAGER` for users of their own branch (as today,
  `requireManageableByCaller`).
- New rules, enforced on save and tested: a non-admin **cannot grant a tick they do not hold
  themselves**, and **nobody can edit their own ticks**. A save containing such a change is
  refused with a clear message naming the box.

### 8b. Branch-type menu narrowing

Unchanged: the sidebar narrowing for hub and vendor (partner) branches
(`NavigationService` `HUB_HIDDEN`, `PARTNER_GROUPS`) stays on top of ticks as a screen-only
rule, as today. Not part of this project.

### 9. Adding a new menu (the easy path)

1. Add one `menu_items` row (code, title, route, parent) by migration. Boxes appear on the
   Role and User Permissions screens automatically; `role_menu` defaults to nothing ticked
   (admins still have it).
2. Put `@ticks.can('<code>', '<ACTION>')` on each of its server actions.
3. Put `can('<code>', '<action>')` on its menu entry and buttons.
If step 2 or 3 is forgotten, the guard test fails and names the gap.

## Left to the builder

- Exact annotation form (SpEL bean vs meta-annotation), cache library settings, endpoint path
  for `/me/ticks`.
- How to derive the baseline per module (test harness vs SQL), as long as §3's "access after
  = access before" holds and is shown by the test.
- Whether to split a module into more than one release.
- Naming of new menu codes where a server action today has no menu (pick the screen that
  uses it).

/**
 * Menu + Permission Management models — mirror the backend `menu_items` hierarchy and
 * the per-user permission matrix one-to-one (see MEMORY/modules/permission.md). No mock
 * shapes: every field here is returned by, or accepted by, an actual endpoint.
 */

/** The four actions a menu leaf's checkboxes offer. Not every module has all four —
 *  see {@link MenuPermissionNode.roleDefault} (a missing key means "not offered", not
 *  "denied"). */
export type CrudAction = 'CREATE' | 'READ' | 'UPDATE' | 'DELETE';
export const CRUD_ACTIONS: CrudAction[] = ['CREATE', 'READ', 'UPDATE', 'DELETE'];

/** The editor's own live state for one leaf — always all four keys, unlike the
 *  server's `roleDefault`/`effective` maps which omit an action the module lacks. */
/** The five boxes of a menu. Download has no module permission behind it: it is a tick only. */
export type TickBox = CrudAction | 'DOWNLOAD';

export type ActionState = Record<CrudAction, boolean> & { DOWNLOAD?: boolean };

/** One node of the plain menu hierarchy — `GET /menu-items/tree`. */
export interface MenuItemNode {
  id: string;
  parentId: string | null;
  code: string;
  title: string;
  icon: string | null;
  route: string | null;
  /** Null for a grouping node (not itself grantable). */
  permissionModule: string | null;
  displayOrder: number;
  active: boolean;
  children: MenuItemNode[];
}

/**
 * One node of a user's annotated menu tree — `GET /users/{id}/menu-permissions`.
 * `roleDefault`/`effective`/`overridden` are keyed by {@link CrudAction}; a key absent
 * from `roleDefault` means the module has no such action at all (checkbox not offered,
 * not merely unchecked). `overridden[action] === true` means the admin explicitly set
 * this user's value away from the role default.
 */
export interface MenuPermissionNode {
  id: string;
  code: string;
  title: string;
  icon: string | null;
  route: string | null;
  module: string | null;
  displayOrder: number;
  roleDefault: Partial<Record<CrudAction, boolean>>;
  effective: Partial<Record<CrudAction, boolean>>;
  overridden: Partial<Record<CrudAction, boolean>>;
  /** True when this menu is decided by permission ticks. */
  switched?: boolean;
  /** The five boxes as the user's roles tick them, and as they apply to this user. */
  tickRoleDefault?: Partial<Record<TickBox, boolean>>;
  tickEffective?: Partial<Record<TickBox, boolean>>;
  /** On the root: the user is an admin, so every box is ticked and locked. */
  admin?: boolean;
  children: MenuPermissionNode[];
}

/** Body of `PUT /users/{id}/menu-permissions`. */
export interface UserMenuPermissionUpdateRequest {
  items: UserMenuPermissionItem[];
}

export interface UserMenuPermissionItem {
  menuItemId: string;
  create: boolean;
  read: boolean;
  update: boolean;
  delete: boolean;
  /** Omitted leaves the stored Download tick as it is. */
  download?: boolean;
}

/** Result of saving a user's menu permissions — mirrors backend
 *  `UserPermissionUpdateResponse`. */
export interface UserPermissionUpdateResult {
  granted: string[];
  revoked: string[];
  effectivePermissions: string[];
}

/** Read a node's value for one action, `false` when the module does not offer it. */
export function actionValue(map: Partial<Record<CrudAction, boolean>>, action: CrudAction): boolean {
  return map[action] === true;
}

/** Whether this node offers a given action's checkbox at all. */
export function hasAction(map: Partial<Record<CrudAction, boolean>>, action: CrudAction): boolean {
  return action in map;
}

/**
 * Builds the same `MenuPermissionNode` shape `GET /users/{id}/menu-permissions` returns,
 * but for a **role** instead of a user — there is no backend endpoint for this because
 * none is needed: the plain hierarchy (`GET /menu-items/tree`) plus the grantable
 * catalogue (already fetched for the flat Assign Permissions view) plus the role's own
 * granted codes is everything `MenuPermissionNodeComponent` needs. Lets Assign
 * Permissions (role) reuse the exact same checkbox tree as User Permissions (user),
 * instead of a second, divergent implementation.
 *
 * `roleDefault`/`effective` both carry the role's *saved* grants (there is no separate
 * "default" above a role — the role's own grant set is the ground truth), so the tree's
 * built-in "differs from default" dot doubles as "differs from what was last saved".
 */
export function buildRoleMenuTree(
  items: MenuItemNode[],
  moduleActions: ReadonlyMap<string, CrudAction[]>,
  grantedCodes: ReadonlySet<string>
): MenuPermissionNode[] {
  return items.map((item) => toRoleMenuNode(item, moduleActions, grantedCodes));
}

function toRoleMenuNode(
  item: MenuItemNode,
  moduleActions: ReadonlyMap<string, CrudAction[]>,
  grantedCodes: ReadonlySet<string>
): MenuPermissionNode {
  const module = item.permissionModule;
  const actions = module ? (moduleActions.get(module) ?? []) : [];
  const state: Partial<Record<CrudAction, boolean>> = {};
  for (const action of actions) state[action] = grantedCodes.has(`${module}_${action}`);
  return {
    id: item.id, code: item.code, title: item.title, icon: item.icon, route: item.route,
    module, displayOrder: item.displayOrder,
    roleDefault: state, effective: state, overridden: {},
    children: item.children.map((child) => toRoleMenuNode(child, moduleActions, grantedCodes))
  };
}

/** Every grantable leaf (a node naming a module) under this node, depth-first —
 *  a group node contributes nothing of its own, only its descendants. */
export function flattenLeaves(node: MenuPermissionNode): MenuPermissionNode[] {
  const own = node.module ? [node] : [];
  return own.concat(node.children.flatMap(flattenLeaves));
}

/** One menu a role holds — body entry of `PUT /roles/{id}/menus` and its response row. */
export interface RoleMenuEntry {
  menuItemId: string;
  canCreate: boolean;
  canRead: boolean;
  canUpdate: boolean;
  canDelete: boolean;
  canDownload: boolean;
}

/**
 * Same tree shape as {@link buildRoleMenuTree}, but the ticks come from the role's own menu
 * assignment (`role_menu`), keyed by menu item id — so two menus sharing a permission module
 * (Tickets and Communication) are independent. `roleDefault`/`effective` carry the saved ticks.
 */
export function buildRoleMenuTreeByMenu(
  items: MenuItemNode[],
  moduleActions: ReadonlyMap<string, CrudAction[]>,
  saved: ReadonlyMap<string, ActionState>
): MenuPermissionNode[] {
  return items.map((item) => {
    const module = item.permissionModule;
    const offered = module ? (moduleActions.get(module) ?? []) : [];
    const state: Partial<Record<CrudAction, boolean>> = {};
    for (const action of offered) state[action] = saved.get(item.id)?.[action] === true;
    return {
      id: item.id, code: item.code, title: item.title, icon: item.icon, route: item.route,
      module, displayOrder: item.displayOrder,
      roleDefault: state, effective: state, overridden: {},
      tickRoleDefault: { DOWNLOAD: saved.get(item.id)?.DOWNLOAD === true },
      children: buildRoleMenuTreeByMenu(item.children, moduleActions, saved)
    };
  });
}

/**
 * One checkbox change on a menu. A menu is only shown when READ is held, so ticking a write
 * action also ticks READ (when the module offers it) and unticking READ clears the rest.
 */
export function applyMenuToggle(
  current: ActionState, action: TickBox, checked: boolean, offered: readonly CrudAction[]
): ActionState {
  const next: ActionState = { ...current, [action]: checked };
  if (checked && action !== 'READ' && offered.includes('READ')) next.READ = true;
  if (!checked && action === 'READ') {
    for (const a of CRUD_ACTIONS) next[a] = false;
    if (next.DOWNLOAD !== undefined) next.DOWNLOAD = false;
  }
  return next;
}

/**
 * One box changed on the User Permissions screen. On a menu decided by permission ticks, Read
 * is the menu itself: unticking it clears the other boxes, and ticking another box ticks Read,
 * so a user is never left able to edit or export something they cannot open. A menu not on
 * ticks yet changes one box alone, as before.
 */
export function applyUserMenuToggle(
  byTicks: boolean, current: ActionState, action: TickBox, checked: boolean
): ActionState {
  return byTicks ? applyMenuToggle(current, action, checked, ['READ']) : { ...current, [action]: checked };
}

/** A leaf's five boxes as they apply to the user now. */
export function tickState(leaf: MenuPermissionNode): ActionState {
  const t = leaf.tickEffective ?? {};
  return {
    CREATE: t.CREATE === true, READ: t.READ === true, UPDATE: t.UPDATE === true,
    DELETE: t.DELETE === true, DOWNLOAD: t.DOWNLOAD === true
  };
}

/** The request body for saving: every menu with at least one tick. */
export function toRoleMenuEntries(state: ReadonlyMap<string, ActionState>): RoleMenuEntry[] {
  const out: RoleMenuEntry[] = [];
  for (const [menuItemId, s] of state) {
    if (s.CREATE || s.READ || s.UPDATE || s.DELETE || s.DOWNLOAD) {
      out.push({ menuItemId, canCreate: s.CREATE, canRead: s.READ, canUpdate: s.UPDATE, canDelete: s.DELETE,
        canDownload: s.DOWNLOAD === true });
    }
  }
  return out;
}

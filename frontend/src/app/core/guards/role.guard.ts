import { CanActivateFn, Router } from '@angular/router';
import { inject } from '@angular/core';
import { toObservable } from '@angular/core/rxjs-interop';
import { filter, map, take, timeout, catchError } from 'rxjs/operators';
import { of } from 'rxjs';
import { MenuGrantService } from '../navigation/menu-grant.service';
import { AuthService } from '../auth/auth.service';
import { PermissionService } from '../auth/permission.service';
import { NavigationService } from '../navigation/navigation.service';
import { NavNode } from '../navigation/navigation.model';


/** Permission-based routing: a route lists `data.roles`; the guard admits any-of.
 *  Empty or missing means "any authenticated user".
 *
 *  A role whose menus come from the role menu screen (any custom role, or a built-in role an
 *  admin assigned menus to) may hold a menu whose route names other roles, so the route is
 *  also admitted when it sits under a menu leaf the user can see: the assignment decides. */
export const roleGuard: CanActivateFn = (route, state) => {
  const auth = inject(AuthService);
  const router = inject(Router);
  const nav = inject(NavigationService);
  const grants = inject(MenuGrantService);
  const perms = inject(PermissionService);
  const required = (route.data?.['roles'] as string[] | undefined) ?? [];
  if (auth.hasAnyRole(required)) return true;
  // A route may also list permission codes: holding any of them admits, whatever the role,
  // so an action an admin granted (e.g. CUSTOMER_CREATE to a Finance User) opens its page.
  const permissions = (route.data?.['permissions'] as string[] | undefined) ?? [];
  if (permissions.length > 0 && perms.hasAnyPermission(permissions)) return true;

  const path = state.url.split(/[?#]/)[0];
  // Assigned menus admit: any visible leaf for a role that follows its assigned menus, and
  // for other roles only a leaf ticked for this user (or held by one of their roles).
  const decide = () => underVisibleLeaf(nav.menu(), path, grants.drivesSidebar() ? null : grants.allowed())
    ? true : router.createUrlTree(['/unauthorized']);
  // On a cold page load (refresh, typed URL) the guard runs before /menu-grants/me answers,
  // so wait for it rather than bounce to /unauthorized.
  if (grants.settled()) return decide();
  return toObservable(grants.settled).pipe(
    filter(Boolean), take(1), timeout(8000), map(decide), catchError(() => of(decide()))
  );
};

function underVisibleLeaf(nodes: NavNode[], path: string, only: ReadonlySet<string> | null): boolean {
  return nodes.some((n) =>
    n.children?.length
      ? underVisibleLeaf(n.children, path, only)
      : !!n.route && (!only || only.has(n.id)) && (path === n.route || path.startsWith(n.route + '/')));
}

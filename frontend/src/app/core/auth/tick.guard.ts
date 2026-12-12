import { CanActivateFn, GuardResult, MaybeAsync, Router } from '@angular/router';
import { inject } from '@angular/core';
import { toObservable } from '@angular/core/rxjs-interop';
import { Observable, from, isObservable } from 'rxjs';
import { catchError, filter, switchMap, take, timeout } from 'rxjs/operators';
import { roleGuard } from '../guards/role.guard';
import { TickAction, TicksService } from './ticks.service';

/** What a route asks for: `data: { tick: { menu: 'booking', action: 'READ' } }`. */
export interface RouteTick { menu: string; action: TickAction; }

/**
 * Opens a route when the user holds the tick it names. `menu` is the sidebar id from
 * navigation.config.ts. While that menu is not decided by ticks yet, the older
 * {@link roleGuard} decides from the route's `roles` / `permissions`, so the same route
 * definition works before and after its module is switched.
 */
export const tickGuard: CanActivateFn = (route, state) => {
  const ticks = inject(TicksService);
  const router = inject(Router);
  // Asked now, while the injection context is still here; used only if the menu is not switched.
  const byRole = roleGuard(route, state);
  const tick = route.data?.['tick'] as RouteTick | undefined;
  if (!tick) return byRole;

  const decide = (): MaybeAsync<GuardResult> => {
    if (!ticks.isSwitched(tick.menu)) return byRole;
    return ticks.can(tick.menu, tick.action) ? true : router.createUrlTree(['/unauthorized']);
  };
  if (ticks.loaded()) return decide();

  // Cold page load (refresh, typed URL): the guard runs before /me/ticks answers, so wait
  // for it rather than bounce to /unauthorized.
  return toObservable(ticks.loaded).pipe(
    filter(Boolean), take(1), timeout(8000),
    switchMap(() => asObservable(decide())),
    catchError(() => asObservable(decide()))
  );
};

function asObservable(result: MaybeAsync<GuardResult>): Observable<GuardResult> {
  return isObservable(result) ? result : from(Promise.resolve(result));
}

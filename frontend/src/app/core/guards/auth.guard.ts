import { CanActivateFn, Router } from '@angular/router';
import { inject } from '@angular/core';
import { catchError, map, of } from 'rxjs';
import { AuthService } from '../auth/auth.service';
import { TokenService } from '../auth/token.service';
import { TokenRefreshService } from '../auth/token-refresh.service';

/**
 * Lets a signed-in user through. The access token lives 15 minutes and the refresh token
 * days, so after a reload or a new tab opened later the access token is often expired while
 * the session is still good: renew it first and only send the user to /login when that fails.
 */
export const authGuard: CanActivateFn = (_route, state) => {
  const auth = inject(AuthService);
  const tokens = inject(TokenService);
  const refresher = inject(TokenRefreshService);
  const router = inject(Router);
  const toLogin = () => router.createUrlTree(['/login'], { queryParams: { returnUrl: state.url } });

  if (auth.isAuthenticated()) return true;
  if (!tokens.refreshToken) return toLogin();
  return refresher.refresh().pipe(
    map(() => {
      auth.reloadFromTokens();
      return auth.isAuthenticated() ? true : toLogin();
    }),
    catchError(() => of(toLogin()))
  );
};

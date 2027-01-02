import { HttpErrorResponse, HttpInterceptorFn, HttpRequest } from '@angular/common/http';
import { inject } from '@angular/core';
import { Router } from '@angular/router';
import { EMPTY, catchError, from, switchMap, throwError } from 'rxjs';
import { AuthService } from '../auth/auth.service';
import { TokenService } from '../auth/token.service';
import { TokenRefreshService } from '../auth/token-refresh.service';
import { SILENT_ERRORS } from '../services/api.service';
import { NotificationService } from '../services/notification.service';
import { API } from '../config/api-endpoints';
import { describeHttpError } from '@shared/utils/error-reason.util';

/** Live price and check calls made while the user is still typing; their own screen shows the result. */
const TYPING_CALL = /\/(calculate|preview|estimate|resolve|validate|check)\b/;

/**
 * The same failure with `error.message` always set to a reason worth showing, so every screen
 * that reads it gets one: no connection, a restarting server and a refused download included.
 */
function withReason(err: HttpErrorResponse, body: unknown, saving: boolean): HttpErrorResponse {
  const envelope = body && typeof body === 'object' && !(body instanceof Event) && !(body instanceof Blob) ? body : {};
  return new HttpErrorResponse({
    error: { ...envelope, message: describeHttpError(err, envelope, saving) },
    headers: err.headers, status: err.status, statusText: err.statusText, url: err.url ?? undefined
  });
}

/**
 * Maps the ApiResponse error envelope to a toast, and — on a 401 with a usable refresh
 * token — rotates the pair (one shared refresh for all parallel 401s, see TokenRefreshService)
 * and replays the request. A failed refresh signs out.
 * Every refused request says why; a screen with its own message replaces the toast.
 */
export const errorInterceptor: HttpInterceptorFn = (req, next) => {
  const router = inject(Router);
  const auth = inject(AuthService);
  const tokens = inject(TokenService);
  const refresher = inject(TokenRefreshService);
  const notify = inject(NotificationService);

  /** Maps a failed (non-refreshable) response to its toast / sign-out. Never refreshes. */
  const handle = (failed: HttpRequest<unknown>, err: HttpErrorResponse) => {
    const envelope = err.error ?? {};
    const isAuthCall = failed.url.includes(API.auth.login) || failed.url.includes(API.auth.refresh);
    const silent = failed.context.get(SILENT_ERRORS);

    // An impersonation session carries no refresh token by design (it hard-expires,
    // see TokenService.beginImpersonation) — so its 401 never reaches the refresh
    // branch. Falling back to the stashed real session beats dumping a
    // SUPER_ADMIN on the login page mid-navigation.
    if (err.status === 401 && !isAuthCall && tokens.isImpersonating) {
      auth.exitImpersonation();
      notify.error('Your impersonation session expired. Returned to your own session.');
      router.navigate(['/dashboard']);
    } else if (err.status === 401 && !isAuthCall) {
      refresher.signOut();
    } else if (isAuthCall && (envelope.errorCode === 'GEO_RESTRICTED' || envelope.errorCode === 'RATE_LIMIT_EXCEEDED')) {
      // The login page renders these inline; a "no permission" toast would be misleading.
    } else if (silent) {
      // Expected-to-sometimes-fail lookup (e.g. resolving a user id that may belong
      // to another tenant/platform tier) — the caller's own catchError handles it.
    } else if ((err.status !== 400 && err.status !== 422) || !TYPING_CALL.test(failed.url)) {
      notify.error(envelope.message);
    }
    return throwError(() => err);
  };

  /** A refused download carries its reason inside a Blob, which has to be read first. */
  const explained = (err: HttpErrorResponse, then: (e: HttpErrorResponse) => ReturnType<typeof handle>) => {
    const body: unknown = err.error;
    const saving = req.method !== 'GET' && !req.url.includes(API.auth.login) && !TYPING_CALL.test(req.url);
    if (!(body instanceof Blob) || !body.type.includes('json')) return then(withReason(err, body, saving));
    return from(body.text().then((t) => JSON.parse(t) as unknown).catch(() => null))
      .pipe(switchMap((parsed) => then(withReason(err, parsed, saving))));
  };

  /** Replays a request with a fresh token. Its errors get the normal mapping but never
   *  re-enter the refresh branch: a 401 here means the new token is also rejected -> sign out. */
  const replay = (access: string) => {
    const retried = req.clone({ headers: req.headers.set('Authorization', `Bearer ${access}`) });
    return next(retried).pipe(catchError((e: HttpErrorResponse) => explained(e, (x) => handle(retried, x))));
  };

  return next(req).pipe(
    catchError((err: HttpErrorResponse) => {
      const isAuthCall = req.url.includes(API.auth.login) || req.url.includes(API.auth.refresh);

      if (err.status === 401 && !isAuthCall && tokens.refreshToken) {
        // Another request already rotated the pair after this one was sent: just replay with
        // the current token. Refreshing again would present an already-rotated refresh token.
        const current = tokens.accessToken;
        if (current && req.headers.get('Authorization') !== `Bearer ${current}`) {
          return replay(current);
        }
        // The shared refresh signs out (once) on a genuine failure; waiters then complete silently.
        return refresher.refresh().pipe(
          catchError(() => EMPTY),
          switchMap((res) => replay(res.accessToken))
        );
      }
      return explained(err, (e) => handle(req, e));
    })
  );
};

import { TestBed } from '@angular/core/testing';
import { Router, UrlTree, provideRouter } from '@angular/router';
import { Observable, firstValueFrom, isObservable, of, throwError } from 'rxjs';
import { authGuard } from './auth.guard';
import { AuthService } from '../auth/auth.service';
import { TokenService } from '../auth/token.service';
import { TokenRefreshService } from '../auth/token-refresh.service';

describe('authGuard', () => {
  let signedIn: boolean;
  let refreshToken: string | null;
  let refresh: ReturnType<typeof vi.fn>;

  function run(): Promise<boolean | UrlTree> {
    const out = TestBed.runInInjectionContext(() =>
      authGuard({} as never, { url: '/hub-operations/load-sheet' } as never));
    return isObservable(out) ? firstValueFrom(out as Observable<boolean | UrlTree>) : Promise.resolve(out as boolean | UrlTree);
  }

  beforeEach(() => {
    signedIn = false;
    refreshToken = 'r1';
    refresh = vi.fn();
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: AuthService, useValue: { isAuthenticated: () => signedIn, reloadFromTokens: () => { signedIn = true; } } },
        { provide: TokenService, useValue: { get refreshToken() { return refreshToken; } } },
        { provide: TokenRefreshService, useValue: { refresh } }
      ]
    });
  });

  const loginUrl = (r: boolean | UrlTree) => TestBed.inject(Router).serializeUrl(r as UrlTree);

  it('lets a signed-in user through without refreshing', async () => {
    signedIn = true;
    expect(await run()).toBe(true);
    expect(refresh).not.toHaveBeenCalled();
  });

  it('renews an expired access token instead of sending the user to sign in', async () => {
    refresh.mockReturnValue(of({ accessToken: 'a2', refreshToken: 'r2' }));
    expect(await run()).toBe(true);
    expect(refresh).toHaveBeenCalledOnce();
  });

  it('goes to sign in, keeping the page, when the refresh token is rejected', async () => {
    refresh.mockReturnValue(throwError(() => new Error('401')));
    expect(loginUrl(await run())).toBe('/login?returnUrl=%2Fhub-operations%2Fload-sheet');
  });

  it('goes to sign in when there is no refresh token', async () => {
    refreshToken = null;
    expect(loginUrl(await run())).toBe('/login?returnUrl=%2Fhub-operations%2Fload-sheet');
    expect(refresh).not.toHaveBeenCalled();
  });
});

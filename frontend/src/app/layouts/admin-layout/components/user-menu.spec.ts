import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { AuthService } from '@core/auth/auth.service';
import { UserMenu } from './user-menu';

describe('UserMenu', () => {
  function items(role: string): string {
    TestBed.configureTestingModule({
      providers: [provideRouter([]), { provide: AuthService, useValue: {
        displayName: () => 'Hub User', user: signal(null), roles: () => [role],
        hasAnyRole: (roles: string[]) => roles.includes(role)
      } }]
    });
    const f = TestBed.createComponent(UserMenu);
    f.detectChanges();
    f.nativeElement.querySelector('.um__trigger').click();
    f.detectChanges();
    const text = document.querySelector('.mat-mdc-menu-panel')?.textContent ?? '';
    TestBed.resetTestingModule();
    return text;
  }

  it('offers Profile and Settings only to those who can open them', () => {
    expect(items('COMPANY_ADMIN')).toContain('Settings');
    const hub = items('HUB_MANAGER');
    expect(hub).not.toContain('Settings');
    expect(hub).not.toContain('Profile');
    expect(hub).toContain('Sign out');
  });
});

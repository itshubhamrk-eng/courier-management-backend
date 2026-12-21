import { TestBed } from '@angular/core/testing';
import { signal } from '@angular/core';
import { of, throwError } from 'rxjs';
import { vi } from 'vitest';
import { ApiService } from '../services/api.service';
import { AuthService } from './auth.service';
import { MyTicks, TickAction, TicksService } from './ticks.service';

function build(answer: MyTicks | 'error', signedIn = true) {
  const get = vi.fn(() => (answer === 'error' ? throwError(() => new Error('down')) : of(answer)));
  const user = signal<{ id: string } | null>(signedIn ? { id: 'u1' } : null);
  TestBed.configureTestingModule({
    providers: [
      { provide: ApiService, useValue: { get } },
      { provide: AuthService, useValue: { user, isAuthenticated: () => user() !== null } }
    ]
  });
  const ticks = TestBed.inject(TicksService);
  TestBed.tick();
  return { ticks, get, user };
}

describe('TicksService', () => {
  it('can() is true for an unswitched menu', () => {
    const { ticks } = build({ admin: false, switchedMenus: ['booking'], ticks: {} });

    expect(ticks.isSwitched('manifest')).toBe(false);
    expect(ticks.can('manifest', 'DELETE')).toBe(true);
  });

  it('can() follows /me/ticks for a switched menu', () => {
    const { ticks } = build({ admin: false, switchedMenus: ['booking'], ticks: { booking: ['READ'] } });

    expect(ticks.isSwitched('booking')).toBe(true);
    expect(ticks.can('booking', 'READ')).toBe(true);
    expect(ticks.can('booking', 'CREATE')).toBe(false);
  });

  it('a switched menu with no ticks is denied', () => {
    const { ticks } = build({ admin: false, switchedMenus: ['booking', 'track'], ticks: { booking: ['READ'] } });

    expect(ticks.can('track', 'READ')).toBe(false);
  });

  it('admin can everything the server lists, and nothing on a locked menu it left out', () => {
    const all: TickAction[] = ['CREATE', 'READ', 'UPDATE', 'DELETE', 'DOWNLOAD'];
    const { ticks } = build({ admin: true, switchedMenus: ['booking', 'track'], ticks: { booking: all } });

    expect(ticks.can('booking', 'DOWNLOAD')).toBe(true);
    expect(ticks.can('track', 'READ')).toBe(false);
  });

  it('refetches after refresh()', () => {
    const { ticks, get } = build({ admin: false, switchedMenus: [], ticks: {} });
    expect(get).toHaveBeenCalledTimes(1);

    ticks.refresh();

    expect(get).toHaveBeenCalledTimes(2);
  });

  it('is loaded after the answer, and a failed fetch treats every menu as unswitched', () => {
    const { ticks } = build('error');

    expect(ticks.loaded()).toBe(true);
    expect(ticks.can('booking', 'CREATE')).toBe(true);
  });

  it('does not fetch when nobody is signed in', () => {
    const { ticks, get } = build({ admin: false, switchedMenus: ['booking'], ticks: {} }, false);

    expect(get).not.toHaveBeenCalled();
    expect(ticks.loaded()).toBe(false);
  });

  it('allBranches() follows /me/ticks, and is unknown until it answers', () => {
    const { ticks } = build({ admin: false, switchedMenus: [], ticks: {}, allBranches: true });
    expect(ticks.allBranches()).toBe(true);

    TestBed.resetTestingModule();
    const placed = build({ admin: false, switchedMenus: [], ticks: {}, allBranches: false });
    expect(placed.ticks.allBranches()).toBe(false);

    TestBed.resetTestingModule();
    const failed = build('error');
    expect(failed.ticks.allBranches()).toBeNull();
  });
});

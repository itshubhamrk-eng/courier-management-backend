import { TestBed } from '@angular/core/testing';
import { of, throwError } from 'rxjs';
import { ApiService } from '@core/services/api.service';
import { AuthService } from '@core/auth/auth.service';
import { TickSwitchReportPanel, TickSwitchRow } from './tick-switch-report-panel';

const ROWS: TickSwitchRow[] = [
  { userName: 'Asha Patil', roleName: null, branchName: 'Pune Main', menuTitle: 'Shipment Search', action: 'UPDATE', module: 'SHIPMENT', wasTicked: false },
  { userName: null, roleName: 'Viewer', branchName: null, menuTitle: 'Shipment Booking', action: 'CREATE', module: 'SHIPMENT', wasTicked: true }
];

describe('TickSwitchReportPanel', () => {
  function render(opts: { admin: boolean; rows?: TickSwitchRow[]; fail?: boolean }) {
    const get = vi.fn(() => (opts.fail ? throwError(() => new Error('403')) : of(opts.rows ?? [])));
    TestBed.resetTestingModule();
    TestBed.configureTestingModule({
      providers: [
        { provide: ApiService, useValue: { get } },
        { provide: AuthService, useValue: { hasAnyRole: () => opts.admin } }
      ]
    });
    const fixture = TestBed.createComponent(TickSwitchReportPanel);
    fixture.detectChanges();
    return { fixture, get, el: fixture.nativeElement as HTMLElement };
  }

  it('lists each box with who, where, which menu and what it said', () => {
    const { el } = render({ admin: true, rows: ROWS });
    const lines = Array.from(el.querySelectorAll('tbody tr')).map((r) =>
      Array.from(r.querySelectorAll('td')).map((c) => c.textContent!.trim()).join(' | '));
    expect(lines).toEqual([
      'Asha Patil | Pune Main | Shipment Search | Update | Was unticked, still allowed',
      'Role: Viewer | — | Shipment Booking | Create | Was ticked, still not allowed'
    ]);
  });

  it('shows nothing when there are no rows', () => {
    expect(render({ admin: true, rows: [] }).el.querySelector('.tsr')).toBeNull();
  });

  it('does not ask the server for a user who is not a company admin', () => {
    const { get, el } = render({ admin: false, rows: ROWS });
    expect(get).not.toHaveBeenCalled();
    expect(el.querySelector('.tsr')).toBeNull();
  });

  it('shows nothing when the request fails', () => {
    expect(render({ admin: true, fail: true }).el.querySelector('.tsr')).toBeNull();
  });

  it('stays hidden after Dismiss until the list changes', () => {
    const first = render({ admin: true, rows: ROWS });
    (first.el.querySelector('.tsr__dismiss') as HTMLButtonElement).click();
    first.fixture.detectChanges();
    expect(first.el.querySelector('.tsr')).toBeNull();
  });
});

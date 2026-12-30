import { TestBed } from '@angular/core/testing';
import { HttpErrorResponse } from '@angular/common/http';
import { Router, provideRouter } from '@angular/router';
import { of, throwError } from 'rxjs';
import { vi } from 'vitest';
import { NotificationService } from '@core/services/notification.service';
import { ShipmentService } from '@features/shipment/shipment.service';
import { TrackBox } from './track-box';

describe('TrackBox', () => {
  const getByTrackingNumber = vi.fn();

  function create(openInNewTab: boolean) {
    getByTrackingNumber.mockReset();
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: ShipmentService, useValue: { getByTrackingNumber } },
        { provide: NotificationService, useValue: { error: vi.fn() } }
      ]
    });
    const f = TestBed.createComponent(TrackBox);
    f.componentRef.setInput('openInNewTab', openInNewTab);
    f.detectChanges();
    return f;
  }

  afterEach(() => vi.restoreAllMocks());

  it('navigates in the same tab by default', () => {
    const f = create(false);
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    const open = vi.spyOn(window, 'open');
    getByTrackingNumber.mockReturnValue(of({ id: 's1' }));
    f.componentInstance.searchControl.setValue('SHP-1');
    f.componentInstance.track();
    expect(navigate).toHaveBeenCalledWith(['/shipments', 's1'], {});
    expect(open).not.toHaveBeenCalled();
  });

  it('opens the shipment in a new tab and clears the box for the next one', () => {
    const f = create(true);
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigate');
    const tab = { location: { href: '' }, close: vi.fn() };
    const open = vi.spyOn(window, 'open').mockReturnValue(tab as unknown as Window);
    getByTrackingNumber.mockReturnValue(of({ id: 's1' }));
    f.componentInstance.searchControl.setValue('SHP-1');
    f.componentInstance.track();
    // Opened before the lookup answers (a popup opened after an async reply is blocked).
    expect(open).toHaveBeenCalledWith('', '_blank');
    expect(tab.location.href).toBe('/shipments/s1');
    expect(navigate).not.toHaveBeenCalled();
    expect(f.componentInstance.searchControl.value).toBe('');
  });

  it('closes the blank tab and keeps the text when nothing matches', () => {
    const f = create(true);
    const tab = { location: { href: '' }, close: vi.fn() };
    vi.spyOn(window, 'open').mockReturnValue(tab as unknown as Window);
    getByTrackingNumber.mockReturnValue(throwError(() => new HttpErrorResponse({ status: 404 })));
    f.componentInstance.searchControl.setValue('NOPE');
    f.componentInstance.track();
    expect(tab.close).toHaveBeenCalled();
    expect(f.componentInstance.notFound()).toBe(true);
    expect(f.componentInstance.searchControl.value).toBe('NOPE');
  });

  it('falls back to the same tab when the browser blocks the new tab', () => {
    const f = create(true);
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    vi.spyOn(window, 'open').mockReturnValue(null);
    getByTrackingNumber.mockReturnValue(of({ id: 's1' }));
    f.componentInstance.searchControl.setValue('SHP-1');
    f.componentInstance.track();
    expect(navigate).toHaveBeenCalledWith(['/shipments', 's1'], {});
  });
  it.each([
    ['Print DRS', 'drs'],
    ['Print Manifest', 'manifest']
  ])('%s opens the shipment with ?print=%s', (label, param) => {
    const f = create(false);
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    getByTrackingNumber.mockReturnValue(of({ id: 's1' }));
    f.componentInstance.searchControl.setValue('SHP-1');
    const button = Array.from((f.nativeElement as HTMLElement).querySelectorAll('app-button'))
      .find((b) => b.querySelector('span')?.textContent?.trim() === label) as HTMLElement;
    expect(button).toBeTruthy();
    button.querySelector('button')!.click();
    expect(navigate).toHaveBeenCalledWith(['/shipments', 's1'], { queryParams: { print: param } });
  });
});

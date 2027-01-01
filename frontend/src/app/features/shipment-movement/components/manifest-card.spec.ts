import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { of } from 'rxjs';
import { vi } from 'vitest';
import { AuthService } from '@core/auth/auth.service';
import { Manifest } from '@core/models/shipment.model';
import { NotificationService } from '@core/services/notification.service';
import { ManifestService } from '@features/manifest/manifest.service';
import { DialogService } from '@shared/components/ui-dialog/dialog.service';
import { ManifestCard } from './manifest-card';

const ship = (id: string, status: string, i = 0) => ({ id, shipmentNumber: id, trackingNumber: `T-${id}`, status, chargeableWeight: 1, numberOfPackages: i + 2 });

describe('ManifestCard', () => {
  function create(statuses: string[]) {
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: AuthService, useValue: { hasAnyRole: () => false } },
        { provide: ManifestService, useValue: { shipments: () => of(statuses.map((s, i) => ship(`S${i}`, s, i))) } },
        { provide: NotificationService, useValue: { error: vi.fn(), success: vi.fn() } },
        { provide: DialogService, useValue: { confirm: vi.fn() } }
      ]
    });
    const f = TestBed.createComponent(ManifestCard);
    f.componentRef.setInput('manifest', { id: 'm1', manifestNumber: 'MFT-1', shipmentCount: statuses.length } as unknown as Manifest);
    f.componentRef.setInput('showInScanAction', true);
    const loaded = vi.fn();
    f.componentInstance.pendingLoaded.subscribe(loaded);
    f.detectChanges();
    return { f, loaded };
  }

  it('counts only DISPATCHED shipments as awaiting receipt', () => {
    const { f, loaded } = create(['DISPATCHED', 'IN_SCAN', 'DELIVERED', 'OUT_FOR_DELIVERY']);
    expect(loaded).toHaveBeenCalledWith(expect.objectContaining({ manifestId: 'm1', pending: 1 }));
    expect(f.nativeElement.textContent).toContain('Receive 1 parcel');
    expect(f.nativeElement.textContent).toContain('3 of 4 received');
  });

  it('reports 0 once every shipment was received, even if since delivered', () => {
    const { loaded } = create(['IN_SCAN', 'DELIVERED']);
    expect(loaded).toHaveBeenCalledWith(expect.objectContaining({ manifestId: 'm1', pending: 0 }));
  });

  it('reports the shipment and AWB numbers it carries, for the worklist search', () => {
    const { loaded } = create(['DISPATCHED', 'IN_SCAN']);
    expect(loaded.mock.calls[0][0].numbers).toEqual(['S0', 'T-S0', 'S1', 'T-S1']);
  });

  it('shows each shipment\'s package QTY and the total packages on the manifest', async () => {
    const { f } = create(['DISPATCHED', 'DISPATCHED', 'DISPATCHED']);
    await f.whenStable();
    f.detectChanges();
    const el: HTMLElement = f.nativeElement;
    const heads = Array.from(el.querySelectorAll('thead th')).map((t) => t.textContent?.trim());
    expect(heads).toContain('Qty');
    const qtyCells = Array.from(el.querySelectorAll('tbody td.tbl--qty')).map((t) => t.textContent?.trim());
    expect(qtyCells).toEqual(['2', '3', '4']);
    expect(el.textContent).toContain('3 shipments · 9 pkgs');
  });
});

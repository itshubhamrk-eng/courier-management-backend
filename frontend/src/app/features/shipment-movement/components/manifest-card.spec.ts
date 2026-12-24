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

const ship = (id: string, status: string) => ({ id, shipmentNumber: id, trackingNumber: `T-${id}`, status, chargeableWeight: 1 });

describe('ManifestCard', () => {
  function create(statuses: string[]) {
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: AuthService, useValue: { hasAnyRole: () => false } },
        { provide: ManifestService, useValue: { shipments: () => of(statuses.map((s, i) => ship(`S${i}`, s))) } },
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
});

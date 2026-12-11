import { Component } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { of } from 'rxjs';
import { ShipmentActivityEntry } from '@core/models/shipment.model';
import { MasterDataService } from '@features/masters/master-data.service';
import { ShipmentService } from '../shipment.service';
import { ShipmentHistoryCard } from './shipment-history-card';

@Component({
  standalone: true,
  imports: [ShipmentHistoryCard],
  template: `<app-shipment-history-card shipmentId="s1" />`
})
class Host {}

const entry = (over: Partial<ShipmentActivityEntry>): ShipmentActivityEntry => ({
  occurredAt: '2026-12-11T10:00:00Z', action: 'X', kind: 'OTHER', title: 'X', description: null,
  userName: 'Asha Shah', userEmail: 'asha@demo.test', userBranch: 'Pune Hub', location: null, remarks: null,
  changes: [], ipAddress: null, device: null, ...over
});

describe('ShipmentHistoryCard', () => {
  function create(rows: ShipmentActivityEntry[]) {
    const activity = vi.fn().mockReturnValue(of(rows));
    TestBed.configureTestingModule({
      providers: [
        provideNoopAnimations(),
        { provide: ShipmentService, useValue: { activity } },
        { provide: MasterDataService, useValue: { options: (src: string) => of(src === 'payment-modes'
            ? [{ value: '11111111-1111-1111-1111-111111111111', label: 'Paid' },
               { value: '22222222-2222-2222-2222-222222222222', label: 'To Pay' }] : []) } }
      ]
    });
    const f = TestBed.createComponent(Host);
    f.detectChanges();
    return { f, activity, text: () => (f.nativeElement as HTMLElement).textContent!.replace(/\s+/g, ' ') };
  }

  it('shows who did an edit, their branch, and each field old → new with readable names', () => {
    const { text, activity } = create([entry({
      kind: 'EDIT', title: 'Shipment edited',
      changes: [
        { field: 'actualWeight', oldValue: 2.5, newValue: 4.2 },
        { field: 'paymentModeId', oldValue: '11111111-1111-1111-1111-111111111111', newValue: '22222222-2222-2222-2222-222222222222' }
      ]
    })]);
    expect(activity).toHaveBeenCalledWith('s1');
    const t = text();
    expect(t).toContain('Shipment edited');
    expect(t).toContain('Asha Shah');
    expect(t).toContain('Pune Hub');
    expect(t.replace(/ /g, '')).toContain('Weight(kg):2.5→4.2');
    expect(t.replace(/ /g, '')).toContain('Paymentmode:Paid→ToPay');
    expect(t).not.toContain('11111111');
  });

  it('hides views until "Show views" is ticked', () => {
    const { f, text } = create([
      entry({ kind: 'VIEW', title: 'Viewed' }),
      entry({ kind: 'STATUS', title: 'Status: Dispatched', location: 'Nagpur Hub (NAG_HUB)' })
    ]);
    expect(text()).toContain('Status: Dispatched');
    expect(text()).toContain('At Nagpur Hub (NAG_HUB)');
    expect(text()).not.toContain('Viewed');
    expect(text()).toContain('Show views (1)');
    const box = f.nativeElement.querySelector('input[type=checkbox]') as HTMLInputElement;
    box.click();
    f.detectChanges();
    expect(text()).toContain('Viewed');
  });
});

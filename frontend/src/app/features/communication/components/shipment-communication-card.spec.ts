import { TestBed } from '@angular/core/testing';
import { of } from 'rxjs';
import { vi } from 'vitest';
import { PermissionService } from '@core/auth/permission.service';
import { CommunicationService } from '../communication.service';
import { ShipmentCommunicationCard } from './shipment-communication-card';

describe('ShipmentCommunicationCard', () => {
  const logsForShipment = vi.fn();

  function create(roles: string[], permissions: string[] = []) {
    logsForShipment.mockReset().mockReturnValue(of([]));
    TestBed.configureTestingModule({
      providers: [
        { provide: CommunicationService, useValue: { logsForShipment } },
        { provide: PermissionService, useValue: {
          hasAnyRole: (r: string[]) => r.some((x) => roles.includes(x)),
          hasPermission: (p: string) => permissions.includes(p)
        } }
      ]
    });
    const f = TestBed.createComponent(ShipmentCommunicationCard);
    f.componentRef.setInput('shipmentId', 's1');
    f.detectChanges();
    return f;
  }

  it('loads and shows the messages for a branch manager', () => {
    const f = create(['BRANCH_MANAGER']);
    expect(logsForShipment).toHaveBeenCalledWith('s1');
    expect(f.nativeElement.textContent).toContain('Communication');
  });

  it('shows them to any role holding NOTIFICATION_READ', () => {
    create(['CUSTOM'], ['NOTIFICATION_READ']);
    expect(logsForShipment).toHaveBeenCalled();
  });

  it('stays hidden and never asks the server for a hub manager, who may not read them', () => {
    const f = create(['HUB_MANAGER']);
    expect(logsForShipment).not.toHaveBeenCalled();
    expect(f.nativeElement.textContent.trim()).toBe('');
  });
});
